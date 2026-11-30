# JavaLand Jupyter Protocol

The :protocol:jupyter module contains JavaLand-owned Jupyter protocol primitives. It is independent of the JShell execution runtime and does not depend on the kernel adapter or JeroMQ.

## Scope

- Parse and validate Jupyter connection-file configuration for TCP and IPC.
- Model message headers and generic message envelopes.
- Encode/decode JSON protocol frames.
- Sign and verify supported Jupyter HMAC signatures (including hmac-sha256).
- Preserve binary buffers independently from JSON message content.

The codec processes signed JSON frames in protocol order: header, parent header, metadata, and content. Binary buffers are carried separately and are not included in the message signature. ZeroMQ identity frames and the <IDS|MSG> delimiter belong to the transport layer. Connection keys are redacted from configuration string representations.

## Integration status

The experimental native launcher uses these protocol primitives with :transport:jupyter-zmq and JupyterKernelCoordinator. The compatibility launcher still uses the transitional JJava adapter/transport. These are intentionally separate launch paths during migration.

## Build

~~~bash
./gradlew :protocol:jupyter:test :protocol:jupyter:build
~~~

Requires JDK 25 and the repository Gradle wrapper.
