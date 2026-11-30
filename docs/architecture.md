# JavaLand Architecture

JavaLand is a Java-first interactive environment. It owns the notebook adapter and developer experience, while reusable execution, protocol, and transport responsibilities remain separate.

## Module architecture

~~~mermaid
flowchart TB
  subgraph Adapters
    K["kernel:jupyter"]
    JB["JBang / script adapters (incremental)"]
    IDE["Future IDE adapters"]
  end
  subgraph Protocol
    P["protocol:jupyter"]
    Z["transport:jupyter-zmq"]
  end
  E["runtime:execution"]
  KA["kernel:api — extension contracts"]
  K --> KA
  K --> P
  K --> Z
  K --> E
  JB --> E
  IDE --> E
  K -. optional integrations .-> A["Aljabr"]
  K -. optional integrations .-> Q["AQLI"]
  K -. optional integrations .-> T["Tafkir"]
~~~

| Module | Owns | Must not own |
| --- | --- | --- |
| runtime:execution | JShell lifecycle, evaluation, classpath, compiler options, source completeness, interruption | Jupyter messages, ZeroMQ, model logic |
| kernel:api | Framework-neutral extension contracts and MIME display values | Jupyter transport, framework implementations, session lifecycle |
| protocol:jupyter | Connection config, message envelope/header, JSON codec, HMAC signing and verification | Socket lifecycle, JShell |
| transport:jupyter-zmq | JeroMQ context/sockets, five channel endpoints, polling, multipart frames, routing identities, binary buffers | Dispatch policy, cell evaluation, MIME rendering |
| kernel:jupyter | Request handlers, coordination, execution/result mapping, stdin, IOPub, display, magics, launchers | Tensor/ML/inference/training implementations |

## Compatibility and native launch paths

The two launch paths coexist intentionally.

~~~mermaid
flowchart LR
  FE[Jupyter frontend] -->|ZMQ| COMPAT
  FE -->|ZMQ| NATIVE
  subgraph COMPAT["Compatibility — default"]
    KL[KernelLauncher] --> JJ[JJava BaseKernel adapter and transport]
    JJ --> JLK[JavaLandKernel]
  end
  subgraph NATIVE["JavaLand native — experimental"]
    NL[NativeJupyterKernelLauncher] --> TR[JupyterZmqTransport]
    NL --> CO[JupyterKernelCoordinator]
    TR <--> CO
    CO <--> H[JavaLandKernelMessageHandler]
  end
  JLK --> EX[JavaExecutionSession]
  H --> EX
~~~

- **Compatibility:** the installed javaland kernelspec launches KernelLauncher. JJava remains the transitional adapter/transport; JavaLandKernel delegates Java evaluation to JavaExecutionSession.
- **Native:** javaland-native launches NativeJupyterKernelLauncher, which reads the connection file, creates the JavaLand-owned JeroMQ transport and protocol coordinator, and installs JavaLandKernelMessageHandler. Its JAR and kernelspec are separate.

The compatibility path has not been replaced. The native path remains experimental pending real frontend validation and supported-platform packaging checks.

## Native execute sequence

~~~mermaid
sequenceDiagram
  autonumber
  participant F as Jupyter frontend
  participant Z as JupyterZmqTransport
  participant C as JupyterKernelCoordinator
  participant H as JavaLandKernelMessageHandler
  participant S as JavaExecutionSession
  F->>Z: Signed Shell execute_request
  Z->>C: Ready message / multipart frames
  C->>C: Verify signature and decode
  C->>H: Dispatch inbound request
  H->>S: Evaluate Java source
  S-->>H: Result and diagnostics
  H-->>C: execute_result and execute_reply
  H-->>C: IOPub stream/display/status events
  C->>Z: Encode and sign outbound messages
  Z-->>F: Shell reply and IOPub events
~~~

Coordinator owns dispatch and event-loop sequencing; transport owns sockets and multipart framing; handler maps Jupyter semantics to runtime operations; execution session owns JShell state and serialization.

## Interactive stdin sequence

~~~mermaid
sequenceDiagram
  autonumber
  participant F as Frontend
  participant C as Coordinator
  participant H as Handler
  participant I as JupyterStdinInputStream
  participant S as JShell
  F->>C: execute_request (cell reads System.in)
  C->>H: Dispatch execute
  H->>S: Evaluate cell
  S->>I: read()
  I->>H: Request input
  H-->>C: input_request on Stdin
  C-->>F: Signed input_request
  F->>C: Signed input_reply
  C->>H: Correlated input_reply
  H->>I: submit(text)
  I-->>S: Bytes and line terminator
  S-->>H: Evaluation completes
  H-->>C: Result and execute_reply
  C-->>F: IOPub and Shell messages
~~~

The stdin stream is bounded and blocks until the frontend replies. Cancellation and shutdown must unblock pending reads. Password-mode Console.readPassword() is not supported yet.

## Output and concurrency

- Caller-owned stdout/stderr streams capture cell output; JVM-global System.out/System.err are not replaced.
- Output is buffered and published after cell execution, not live streamed.
- MIME bundles can carry binary buffers separately from JSON content.
- Display supports display, update by display ID, and clear-output events.
- JShell operations are serialized per session; interruption can be requested from another thread.
- Native ZeroMQ operations stay on the coordinator thread. Shell scheduling is bounded; capacity includes queued/running work and completed replies awaiting delivery. Control and Heartbeat remain serviceable while Shell work is queued.
- Transport, poller, scheduler, handler, stdin request, and execution session require explicit close/cancel ownership.
- Notebook code is not sandboxed; it executes with kernel-process permissions. Use OS/container isolation for untrusted code.

## Optional integrations

Aljabr owns tensors, models, and compute; AQLI owns inference and serving; Tafkir owns training and adaptation. JavaLand may provide notebook adapters but must not duplicate their domain implementations. A plain JavaLand kernel must remain useful without these libraries.

## Optional extension architecture

The kernel exposes a framework-neutral notebook display SPI. Integrations provide `NotebookDisplayProvider` implementations through Java `ServiceLoader`; the adapter converts their MIME bundles into the active Jupyter display contract. Extension JARs are loaded from `JAVALAND_EXTENSIONS` at kernel startup. The kernel itself does not depend on Aljabr, AQLI, or Tafkir artifacts.

~~~mermaid
sequenceDiagram
  participant U as Notebook value
  participant K as Kernel display adapter
  participant R as Display provider registry
  participant P as Optional provider JAR
  participant B as Built-in renderer
  U->>K: Display Java value
  K->>R: Find matching provider
  R->>P: supports(value)
  alt provider supports value
    P-->>R: MIME bundle
    R-->>K: Extension display
  else no provider claims value
    R-->>K: No match
    K->>B: Render built-in value
    B-->>K: DisplayData or plain fallback
  end
~~~

Providers are discovered once per kernel process, ordered by descending priority then stable ID, and execute with the kernel process permissions. Restart the kernel after changing extension JARs. See [extension development](extensions.md).

## Current status

| Area | Status |
| --- | --- |
| JShell execution session | Implemented in runtime:execution |
| Jupyter protocol primitives | Implemented in protocol:jupyter |
| JeroMQ transport and poller | Implemented in transport:jupyter-zmq |
| Compatibility launcher | Default path; JJava adapter remains |
| Native launcher and coordinator | Separate experimental path |
| Real JeroMQ interoperability tests | Added for coordinator, channels, stdin, and shutdown |
| Real frontend smoke harness | Optional developer harness; still needs target-environment execution |
| Full JBang workflow | Incremental; no complete-parity claim |
| AI framework integrations | Optional |

Next prioritize real frontend validation, then separate remaining legacy kernel-facade dependencies from reusable execution/display services. Do not remove JJava from compatibility until its responsibilities have a verified replacement.
