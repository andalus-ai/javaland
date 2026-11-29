#!/usr/bin/env python3
"""Exercise an installed JavaLand kernel through the Jupyter client protocol.

This optional integration harness requires jupyter_client only in the test
environment; JavaLand's runtime and packaged kernel remain Java-only.
"""

from __future__ import annotations

import argparse
import queue
import sys
import time
from typing import Any

try:
    from jupyter_client import KernelManager
except ImportError as exc:  # pragma: no cover - optional test dependency
    raise SystemExit(
        "Missing optional test dependency: jupyter_client. "
        "Install it with python3 -m pip install -r requirements-native-smoke.txt."
    ) from exc


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run Jupyter frontend smoke tests against an installed JavaLand kernel."
    )
    parser.add_argument("--kernel-name", default="javaland-native")
    parser.add_argument("--timeout-secs", type=float, default=30.0)
    parser.add_argument("--skip-stdin", action="store_true")
    parser.add_argument(
        "--include-interrupt",
        action="store_true",
        help="Also exercise Control-channel interrupt (may be environment-sensitive).",
    )
    return parser.parse_args()


def receive_shell_reply(client: Any, parent_id: str, timeout: float) -> dict:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            message = client.get_shell_msg(timeout=min(0.25, max(0.01, deadline - time.monotonic())))
        except queue.Empty:
            continue
        if message.get("parent_header", {}).get("msg_id") == parent_id:
            return message.get("content", {})
    raise TimeoutError(f"Timed out waiting for Shell reply to message {parent_id}")


def receive_iopub_idle(
    client: Any,
    parent_id: str,
    timeout: float,
    *,
    stdin_value: str | None = None,
) -> list[dict]:
    deadline = time.monotonic() + timeout
    messages: list[dict] = []
    stdin_replied = False

    while time.monotonic() < deadline:
        if stdin_value is not None and not stdin_replied:
            try:
                stdin_message = client.get_stdin_msg(timeout=0.05)
            except queue.Empty:
                stdin_message = None
            if stdin_message is not None:
                request_parent = stdin_message.get("parent_header", {}).get("msg_id")
                if request_parent == parent_id and stdin_message.get("msg_type") == "input_request":
                    client.input(stdin_value)
                    stdin_replied = True

        try:
            message = client.get_iopub_msg(timeout=0.1)
        except queue.Empty:
            continue

        if message.get("parent_header", {}).get("msg_id") != parent_id:
            continue
        messages.append(message)
        content = message.get("content", {})
        if message.get("msg_type") == "status" and content.get("execution_state") == "idle":
            if stdin_value is not None and not stdin_replied:
                raise AssertionError("Execution became idle without requesting frontend stdin")
            return messages

    raise TimeoutError(f"Timed out waiting for IOPub idle for message {parent_id}")


def execute(
    client: Any,
    source: str,
    timeout: float,
    *,
    stdin_value: str | None = None,
) -> tuple[dict, list[dict]]:
    message_id = client.execute(source, allow_stdin=stdin_value is not None)
    iopub = receive_iopub_idle(client, message_id, timeout, stdin_value=stdin_value)
    reply = receive_shell_reply(client, message_id, timeout)
    if reply.get("status") != "ok":
        raise AssertionError(f"Execution failed: {reply}")
    return reply, iopub


def assert_request_reply(client: Any, request_id: str, timeout: float, label: str) -> dict:
    reply = receive_shell_reply(client, request_id, timeout)
    if not reply:
        raise AssertionError(f"{label} reply was empty")
    return reply


def main() -> int:
    args = parse_args()
    manager = KernelManager(kernel_name=args.kernel_name)
    client = None
    checks: list[str] = []

    try:
        manager.start_kernel()
        client = manager.client()
        client.start_channels()
        client.wait_for_ready(timeout=args.timeout_secs)
        checks.append("kernel startup and kernel_info")

        kernel_info_id = client.kernel_info()
        kernel_info = assert_request_reply(client, kernel_info_id, args.timeout_secs, "kernel_info")
        if kernel_info.get("implementation") != "javaland":
            raise AssertionError(f"Unexpected kernel implementation: {kernel_info.get('implementation')!r}")

        execute_reply, output_messages = execute(
            client,
            'System.out.println("javaland-frontend-stdout"); 6 * 7;',
            args.timeout_secs,
        )
        if not any(
            message.get("msg_type") == "stream"
            and "javaland-frontend-stdout" in message.get("content", {}).get("text", "")
            for message in output_messages
        ):
            raise AssertionError("Expected Java stdout stream was not published")
        if not any(
            message.get("msg_type") == "execute_result"
            and "42" in str(message.get("content", {}).get("data", {}))
            for message in output_messages
        ):
            raise AssertionError("Expected JShell execute_result containing 42 was not published")
        if execute_reply.get("execution_count", 0) < 1:
            raise AssertionError("Execution count was not advanced")
        checks.append("cell execution and IOPub stdout/result")

        completion_id = client.complete("Str", 3)
        completion = assert_request_reply(client, completion_id, args.timeout_secs, "complete")
        matches = completion.get("matches", [])
        if not any(match.startswith("String") for match in matches):
            raise AssertionError(f"Expected String completion, received: {matches}")
        checks.append("completion")

        inspect_source = "String.substring"
        inspect_id = client.inspect(inspect_source, len(inspect_source), detail_level=0)
        inspection = assert_request_reply(client, inspect_id, args.timeout_secs, "inspect")
        if not inspection.get("found"):
            raise AssertionError(f"Expected documentation for {inspect_source}")
        checks.append("inspection")

        history_id = client.history(hist_access_type="tail", n=10, output=False, raw=True)
        history = assert_request_reply(client, history_id, args.timeout_secs, "history")
        if not history.get("history"):
            raise AssertionError("Expected input history entries")
        checks.append("input history")

        if not args.skip_stdin:
            _, stdin_messages = execute(
                client,
                "new java.util.Scanner(System.in).nextLine();",
                args.timeout_secs,
                stdin_value="javaland-frontend-stdin",
            )
            if not any(
                message.get("msg_type") == "execute_result"
                and "javaland-frontend-stdin" in str(message.get("content", {}).get("data", {}))
                for message in stdin_messages
            ):
                raise AssertionError("Frontend stdin reply was not returned as an execute_result")
            checks.append("stdin request/reply")

        if args.include_interrupt:
            running_id = client.execute("Thread.sleep(60000);", allow_stdin=False)
            deadline = time.monotonic() + min(5.0, args.timeout_secs)
            busy_seen = False
            while time.monotonic() < deadline:
                try:
                    message = client.get_iopub_msg(timeout=0.1)
                except queue.Empty:
                    continue
                if (
                    message.get("parent_header", {}).get("msg_id") == running_id
                    and message.get("msg_type") == "status"
                    and message.get("content", {}).get("execution_state") == "busy"
                ):
                    busy_seen = True
                    break
            if not busy_seen:
                raise TimeoutError("Kernel did not publish busy status before interrupt")
            manager.interrupt_kernel()
            interrupted_reply = receive_shell_reply(client, running_id, args.timeout_secs)
            if interrupted_reply.get("status") != "error":
                raise AssertionError(f"Expected interrupted execution to return error status: {interrupted_reply}")
            checks.append("Control-channel interrupt")

        manager.shutdown_kernel(now=False)
        if manager.is_alive():
            raise AssertionError("Kernel process remained alive after shutdown request")
        checks.append("Control-channel shutdown")

        print(f"JavaLand Jupyter frontend smoke test passed: {args.kernel_name}")
        for check in checks:
            print(f"  - {check}")
        return 0
    except Exception as exc:
        print(f"JavaLand Jupyter frontend smoke test failed: {exc}", file=sys.stderr)
        return 1
    finally:
        if client is not None:
            client.stop_channels()
        try:
            if manager.has_kernel:
                manager.shutdown_kernel(now=False)
        except Exception as exc:
            print(f"Warning: kernel shutdown cleanup failed: {exc}", file=sys.stderr)


if __name__ == "__main__":
    raise SystemExit(main())
