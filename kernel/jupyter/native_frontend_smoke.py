#!/usr/bin/env python3
"""Exercise the experimental JavaLand kernel through the Jupyter client protocol.

Requires the optional test dependency: python -m pip install jupyter_client.
The JavaLand runtime itself remains Java-only.
"""

from __future__ import annotations

import argparse
import sys
import time
from typing import Any

from jupyter_client import KernelManager
from jupyter_client.kernelspec import NoSuchKernel


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kernel-name", default="javaland-native")
    parser.add_argument("--timeout", type=float, default=30.0)
    parser.add_argument(
        "--include-interrupt",
        action="store_true",
        help="Also verify Control-channel interruption (may vary by OS/JVM).",
    )
    return parser.parse_args()


def wait_for_iopub_idle(
    client: Any,
    parent_id: str,
    timeout: float,
    stdin_reply: str | None = None,
) -> list[dict[str, Any]]:
    deadline = time.monotonic() + timeout
    events: list[dict[str, Any]] = []
    stdin_replied = False

    while time.monotonic() < deadline:
        remaining = max(0.1, min(1.0, deadline - time.monotonic()))
        try:
            message = client.get_iopub_msg(timeout=remaining)
        except Exception as exc:
            if exc.__class__.__name__ in {"Empty", "TimeoutError"}:
                message = None
            else:
                raise
        if message and message.get("parent_header", {}).get("msg_id") == parent_id:
            events.append(message)
            if message.get("msg_type") == "status" and message.get("content", {}).get("execution_state") == "idle":
                return events

        if stdin_reply is not None and not stdin_replied:
            try:
                request = client.get_stdin_msg(timeout=0.05)
            except Exception as exc:
                if exc.__class__.__name__ in {"Empty", "TimeoutError"}:
                    request = None
                else:
                    raise
            if request and request.get("parent_header", {}).get("msg_id") == parent_id:
                client.input(stdin_reply)
                stdin_replied = True

    raise TimeoutError(f"Timed out waiting for IOPub idle for request {parent_id}")


def shell_reply(client: Any, msg_id: str, timeout: float) -> dict[str, Any]:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        reply = client.get_shell_msg(timeout=max(0.1, deadline - time.monotonic()))
        if reply.get("parent_header", {}).get("msg_id") == msg_id:
            return reply
    raise TimeoutError(f"Timed out waiting for Shell reply for request {msg_id}")


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)
    print(f"  PASS  {message}")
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

    try:
        manager.start_kernel()
        client = manager.client()
        client.start_channels()
        client.wait_for_ready(timeout=args.timeout)
        check(True, "kernel startup and kernel_info handshake")

        execute_id = client.execute("var javalandSmokeAnswer = 40; javalandSmokeAnswer + 2;")
        events = wait_for_iopub_idle(client, execute_id, args.timeout)
        execute_reply = shell_reply(client, execute_id, args.timeout)
        check(execute_reply.get("content", {}).get("status") == "ok", "Java cell execution")
        rendered = [
            output
            for event in events
            if event.get("msg_type") == "execute_result"
            for output in event.get("content", {}).get("data", {}).values()
        ]
        check(any("42" in str(value) for value in rendered), "execute_result MIME output")

        completion_id = client.complete("System.out.pr", cursor_pos=len("System.out.pr"))
        completion = shell_reply(client, completion_id, args.timeout).get("content", {})
        check(completion.get("status") == "ok" and isinstance(completion.get("matches"), list),
              "completion request")

        inspect_code = "java.lang.String"
        inspect_id = client.inspect(inspect_code, cursor_pos=len(inspect_code), detail_level=1)
        inspection = shell_reply(client, inspect_id, args.timeout).get("content", {})
        check(inspection.get("status") == "ok" and isinstance(inspection.get("found"), bool),
              "inspect request")

        completeness_id = client.is_complete("int javalandSmokeComplete = 7;")
        completeness = shell_reply(client, completeness_id, args.timeout).get("content", {})
        check(completeness.get("status") in {"complete", "incomplete", "invalid"},
              "is_complete request")

        history_id = client.history(hist_access_type="tail", n=10, output=False, raw=True)
        history = shell_reply(client, history_id, args.timeout).get("content", {})
        check(isinstance(history.get("history"), list), "history request")

        stdin_id = client.execute("new java.util.Scanner(System.in).nextLine();")
        stdin_events = wait_for_iopub_idle(client, stdin_id, args.timeout, stdin_reply="javaland-stdin-ok")
        stdin_reply = shell_reply(client, stdin_id, args.timeout).get("content", {})
        stdin_data = [
            value
            for event in stdin_events
            if event.get("msg_type") == "execute_result"
            for value in event.get("content", {}).get("data", {}).values()
        ]
        check(stdin_reply.get("status") == "ok", "stdin request/reply execution")
        check(any("javaland-stdin-ok" in str(value) for value in stdin_data), "stdin reply reaches JShell")

        if args.include_interrupt:
            interrupt_id = client.execute("Thread.sleep(30000);")
            time.sleep(0.5)
            manager.interrupt_kernel()
            wait_for_iopub_idle(client, interrupt_id, args.timeout)
            interrupted = shell_reply(client, interrupt_id, args.timeout).get("content", {})
            check(interrupted.get("status") in {"error", "abort"}, "Control-channel interrupt")

        print("Native JavaLand Jupyter frontend smoke test passed.")
        return 0
    except NoSuchKernel:
        print(
            f"Kernel spec '{args.kernel_name}' was not found. Build and install it first "
            "(see kernel/jupyter/README.md).",
            file=sys.stderr,
        )
        return 2
    except Exception as exc:
        print(f"Native JavaLand Jupyter frontend smoke test failed: {exc}", file=sys.stderr)
        return 1
    finally:
        if client is not None:
            client.stop_channels()
        if manager.has_kernel:
            manager.shutdown_kernel(now=True)


if __name__ == "__main__":
    raise SystemExit(main())
