# JavaLand

JavaLand is a Java-first interactive development environment for Jupyter, JShell, and JBang. It provides persistent JVM-backed Java execution while keeping execution, protocol, transport, and optional ecosystem integrations independently reusable.

**Current status:** the existing javaland kernelspec is the compatibility path. A separate javaland-native kernelspec exercises the JavaLand-owned protocol, JeroMQ transport, coordinator, and message handler. The native path remains experimental until real frontend validation passes on supported environments.

## One-command install

On macOS or Linux, install the compatibility kernel and its prerequisites with:

~~~bash
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | bash
~~~

The installer reuses JDK 25 and JupyterLab when available; otherwise it installs a user-local Temurin JDK and/or an isolated JupyterLab environment. Gradle is downloaded into the JavaLand user directory and its checksum is verified. See [installation](docs/installation.md) for platform requirements and options.

## Start here

- [Architecture](docs/architecture.md) — module boundaries, architecture and sequence diagrams, compatibility/native paths.
- [Extensions](docs/extensions.md) — ServiceLoader display providers and optional framework integration.
- [Installation](docs/installation.md) — build artifacts, install both kernels, verify, troubleshoot, and run frontend smoke tests.
- [Releasing](docs/releasing.md) — version tags, GitHub Releases, and Maven package publishing.
- [Usage and examples](docs/usage-and-examples.md) — persistent Java cells, output, stdin, display, magics, dependencies.
- [Jupyter kernel guide](kernel/jupyter/README.md) — implementation details and migration notes.

## Quick start

From the repository root, build the compatibility and native artifacts:

~~~bash
./gradlew :kernel:jupyter:fatJar
./gradlew :kernel:jupyter:nativeFatJar
~~~

Install the compatibility kernel:

~~~mermaid
flowchart TB
  NB[Notebook frontend] --> K[Kernel adapter]
  K --> API[Framework-neutral kernel API]
  K --> E[Persistent JShell execution]
  K --> D[Display and MIME publishing]
  K --> C[Completion and inspection]
  K -. optional .-> A[Aljabr]
  K -. optional .-> Q[AQLI]
  K -. optional .-> T[Tafkir]
~~~

| Gradle module | Responsibility |
| --- | --- |
| runtime:execution | Reusable persistent JDK JShell session API |
| kernel:api | Framework-neutral public extension contracts |
| protocol:jupyter | Connection configuration, message model, JSON codec, HMAC signatures |
| transport:jupyter-zmq | JeroMQ sockets, channel polling, multipart framing, routing identities |
| kernel:jupyter | Kernel adapters, coordination, notebook output, magics, launchers |

## Quick start

From the repository root, build the compatibility and native artifacts:

~~~bash
gradle :kernel:jupyter:fatJar
gradle :kernel:jupyter:nativeFatJar
~~~

Install the compatibility kernel:

~~~bash
cd kernel/jupyter
python3 install.py --user
~~~

Install the experimental native kernel alongside it:

~~~bash
python3 install_native.py --user
python3 doctor.py --native
~~~

The native installer registers **JavaLand Native (Experimental)** as javaland-native; it does not replace javaland. See the [installation guide](docs/installation.md).

## Example

~~~java
import java.util.stream.IntStream;
int[] values = IntStream.rangeClosed(1, 5).toArray();
int sum = IntStream.of(values).sum();
sum
~~~

Variables and imports remain available in subsequent cells. See [usage and examples](docs/usage-and-examples.md).

## Andalus ecosystem

- [Aljabr](https://github.com/andalus-ai/aljabr): Java tensor, ML, and compute foundation.
- [AQLI](https://github.com/andalus-ai/aqli): model inference, runtime execution, and serving.
- [Tafkir](https://github.com/andalus-ai/tafkir): training, fine-tuning, and adaptation.

These integrations are optional. A plain JavaLand kernel must remain useful without them.

## Development

The repository targets JDK 25:

~~~bash
gradle :runtime:execution:test
gradle :protocol:jupyter:test
gradle :transport:jupyter-zmq:test
gradle :kernel:jupyter:test
~~~

See [AGENTS.md](AGENTS.md) for engineering principles and verification expectations.

## Principles

Separate execution, protocol, transport, lifecycle, display, and integrations. Prefer cohesive reusable components, avoid god classes, keep public APIs usable without Jupyter, and distinguish implemented behavior from experimental or planned work.

## License

Apache License 2.0.
