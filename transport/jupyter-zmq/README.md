# JavaLand Jupyter ZeroMQ Transport

The :transport:jupyter-zmq module owns the ZeroMQ-specific portion of the Jupyter wire protocol.

- Binds Shell, Control, IOPub, Stdin, and Heartbeat endpoints.
- Owns JeroMQ context and socket lifecycle.
- Preserves ROUTER identities, the <IDS|MSG> delimiter, signed JSON frames, and trailing binary buffers.
- Polls readiness across the five channels using a context-owned JeroMQ poller.

The poller reports ready channels only. It does not decode, dispatch, or execute messages; those responsibilities belong to the kernel coordinator.

## Integration status

The experimental NativeJupyterKernelLauncher wires this transport to JupyterKernelCoordinator, JupyterMessageCodec, and JavaLandKernelMessageHandler. The compatibility KernelLauncher continues to use JJava's transitional adapter/transport. Do not describe this module as unwired; it is active on the native experimental path, not yet the default compatibility path.

## Build

~~~bash
./gradlew :transport:jupyter-zmq:test :transport:jupyter-zmq:build
~~~

Requires JDK 25 and the repository Gradle wrapper.
