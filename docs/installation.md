# Installation and setup

JavaLand provides two independently installed Jupyter kernelspecs:

- javaland — compatibility kernel and current default.
- javaland-native — experimental JavaLand-owned protocol/ZeroMQ path.

They can coexist. Installing native does not replace the compatibility kernelspec.

## Prerequisites

- JDK 25 (current repository baseline).
- Gradle compatible with the repository build.
- Python 3 for installer scripts.
- Jupyter Notebook or JupyterLab.
- Optional jupyter_client dependency only for native frontend smoke testing.

Notebook code executes as the local kernel process user. This is not a security sandbox; do not run untrusted code without OS-level isolation.

## Build

From repository root:

~~~bash
./gradlew :kernel:jupyter:fatJar
./gradlew :kernel:jupyter:nativeFatJar
~~~

| Artifact | Entry point | Use |
| --- | --- | --- |
| kernel/jupyter/build/libs/javaland-kernel.jar | KernelLauncher | Compatibility kernelspec |
| kernel/jupyter/build/libs/javaland-kernel-native.jar | NativeJupyterKernelLauncher | Native experimental kernelspec |

The native artifact is separate and must not be substituted for the compatibility jar.

## Install compatibility

~~~bash
cd kernel/jupyter
python3 install.py --user
python3 doctor.py
~~~

Use python3 install.py --help for supported targets and jar overrides. The installer rejects stale artifacts unless explicitly overridden.

## Install native

From kernel/jupyter:

~~~bash
python3 install_native.py --user --dry-run
python3 install_native.py --user
python3 doctor.py --native
~~~

This registers javaland-native with display name **JavaLand Native (Experimental)** and installs its own native JAR. Use python3 install_native.py --help for prefix/sys-prefix and artifact override options.

## Verify

~~~bash
jupyter kernelspec list
~~~

Both names should appear if both installers were used. Select by display name in Jupyter. Existing notebooks using javaland remain on the compatibility path.

## Run native launcher directly

For low-level debugging, supply a valid Jupyter connection file:

~~~bash
java -jar kernel/jupyter/build/libs/javaland-kernel-native.jar /path/to/jupyter-connection.json
~~~

Normally Jupyter creates this file; prefer installing the kernelspec.

## Real frontend smoke test

After installing native:

~~~bash
cd kernel/jupyter
python3 -m pip install -r requirements-native-smoke.txt
python3 native_frontend_smoke.py
~~~

The optional harness uses Python jupyter_client as a test driver only. It is not packaged into the Java kernel or a runtime dependency. It checks startup, execution/MIME output, completion, inspection, completeness, history, and stdin. Add --include-interrupt to test Control-channel interruption.

Run in a real local environment with TCP/ZeroMQ support and a compatible JDK. Compile and socket-level tests are not substitutes for frontend validation. Keep native experimental until this passes on supported environments.

## Troubleshooting

- **Kernel not listed:** run jupyter kernelspec list; confirm installer and frontend use the same Python/Jupyter environment.
- **Wrong JAR:** run doctor.py or doctor.py --native; rebuild and reinstall stale artifacts.
- **Native startup failure:** inspect installed kernel.json and verify argv points to native JAR.
- **Connection/bind errors:** confirm local TCP sockets are permitted and no sandbox policy blocks JeroMQ.
- **JShell/compiler errors:** verify the kernel process uses JDK 25.
- **Stdin hangs:** verify frontend stdin support and check for stale kernel processes.

## Uninstall

~~~bash
jupyter kernelspec uninstall javaland-native
jupyter kernelspec uninstall javaland
~~~

Uninstall only the kernel you intend to remove.
