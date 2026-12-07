# Installation and setup

JavaLand provides two independently installed Jupyter kernelspecs:

- javaland — compatibility kernel and current default.
- javaland-native — experimental JavaLand-owned protocol/ZeroMQ path.

They can coexist. Installing native does not replace the compatibility kernelspec.

## One-command installer

On macOS or Linux, the quickest path is:

~~~bash
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | bash
~~~

To install and launch JupyterLab immediately:

~~~bash
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | bash -s -- --launch
~~~

The installer sets up the **compatibility** `javaland` kernelspec only. It:

1. Reuses an existing JDK 25, or downloads Eclipse Temurin 25 into `~/.javaland/jdks` without replacing a system JDK.
2. Reuses an existing JupyterLab command, or creates `~/.javaland/venv` and installs JupyterLab there.
3. Downloads Gradle 9.9.3 into `~/.javaland/cache` and verifies its published SHA-256 checksum.
4. Downloads a clean JavaLand source snapshot, builds the standalone kernel JAR, and installs the user kernelspec.
5. Writes `~/.javaland/env.sh` for adding the managed JDK and JupyterLab to the current shell PATH.

The installer does not use `sudo` for JDK, Gradle, JupyterLab, or kernel installation. Python 3.10 or newer is required. If it is missing, the installer may use the detected system package manager (and request administrator approval) to install Python; on macOS without Python 3 it requires Homebrew. Supported targets are macOS and Linux on x64 and ARM64. Existing system JDKs and Python/Jupyter environments are not overwritten. If JupyterLab is not available, the isolated JavaLand virtual environment is used for both JupyterLab and kernelspec installation.

Useful options and overrides:

~~~bash
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | bash -s -- --help
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | JAVALAND_HOME="$HOME/tools/javaland" bash
curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | JAVALAND_REF=main bash
~~~

After installation:

~~~bash
source ~/.javaland/env.sh
jupyter kernelspec list
jupyter lab
~~~

The kernelspec records the absolute Java executable path, so the kernel can start even if the JDK is not globally added to PATH. The installer intentionally does not install the experimental `javaland-native` kernelspec.

## Prerequisites

- JDK 25 (current repository baseline).
- Gradle 9.9.3 for manual builds (the one-command installer downloads it automatically).
- Python 3.10 or newer for installer scripts.
- Jupyter Notebook or JupyterLab.
- Optional jupyter_client dependency only for native frontend smoke testing.

Notebook code executes as the local kernel process user. This is not a security sandbox; do not run untrusted code without OS-level isolation.

## Build

From repository root:

~~~bash
gradle :kernel:jupyter:fatJar
gradle :kernel:jupyter:nativeFatJar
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

After building and installing native:

~~~bash
cd kernel/jupyter
python3 -m pip install -r requirements-native-smoke.txt
python3 native_frontend_smoke.py
~~~

The optional harness uses Python jupyter_client as a test driver only. It is not packaged into the Java kernel or a runtime dependency. It checks startup, execution/MIME output, completion, inspection, completeness, history, and stdin. Add --include-interrupt to test Control-channel interruption.

The CI workflow builds the native artifact, installs the experimental kernelspec into an isolated temporary prefix, and runs this frontend smoke test on Ubuntu with JDK 25 for every pull request and main-branch push. This validates the actual Jupyter client/kernel handshake and request flow rather than relying only on compilation and protocol unit tests.

CI coverage is one Linux environment, not a substitute for local validation on other supported operating systems. Keep native experimental until the smoke test has also been exercised on the supported macOS/Linux targets, including the intended JDK configuration.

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
