#!/usr/bin/env bash
#
# JavaLand one-command installer.
# Usage: curl -fsSL https://raw.githubusercontent.com/andalus-ai/javaland/main/scripts/install.sh | bash
#
set -euo pipefail

REPOSITORY="andalus-ai/javaland"
REF="${JAVALAND_REF:-main}"
JAVALAND_HOME="${JAVALAND_HOME:-$HOME/.javaland}"
GRADLE_VERSION="${JAVALAND_GRADLE_VERSION:-9.9.3}"
LAUNCH=false

usage() {
  cat <<'EOF'
JavaLand installer

Usage:
  bash install.sh [--home DIR] [--launch]

Options:
  --home DIR   Installation directory (default: ~/.javaland)
  --launch     Start JupyterLab after installation
  -h, --help   Show this help

The installer keeps its JDK, Gradle distribution, Jupyter virtual environment,
and source checkout under the selected home directory. It does not replace a
system JDK or install packages globally. A system package manager is used only
if Python 3 is missing.
EOF
}

while (($#)); do
  case "$1" in
    --home)
      [[ $# -ge 2 ]] || { echo "Missing value for --home" >&2; exit 2; }
      JAVALAND_HOME="$2"; shift 2 ;;
    --launch) LAUNCH=true; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

say() { printf '\n\033[1;36mJavaLand\033[0m %s\n' "$*"; }
fail() { echo "JavaLand installer: $*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || fail "Required command not found: $1"; }

OS="$(uname -s)"
ARCH="$(uname -m)"
case "$OS" in
  Darwin) ADOPTIUM_OS="mac" ;;
  Linux) ADOPTIUM_OS="linux" ;;
  *) fail "Supported operating systems are macOS and Linux (detected: $OS)." ;;
esac
case "$ARCH" in
  x86_64|amd64) ADOPTIUM_ARCH="x64" ;;
  arm64|aarch64) ADOPTIUM_ARCH="aarch64" ;;
  *) fail "Unsupported CPU architecture: $ARCH." ;;
esac

need curl
need tar
need find
mkdir -p "$JAVALAND_HOME" "$JAVALAND_HOME/cache" "$JAVALAND_HOME/jdks" "$JAVALAND_HOME/bin"
JAVALAND_HOME="$(cd "$JAVALAND_HOME" && pwd)"
TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/javaland-install.XXXXXX")"
trap 'rm -rf "$TMP_DIR"' EXIT

run_as_root() {
  if [[ "$(id -u)" -eq 0 ]]; then "$@"
  elif command -v sudo >/dev/null 2>&1; then sudo "$@"
  else fail "Administrator privileges are required to install Python 3 with the system package manager (sudo not found)."
  fi
}

select_python() {
  local candidate
  for candidate in python3.13 python3.12 python3.11 python3.10 python3; do
    if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys; raise SystemExit(0 if sys.version_info >= (3, 10) else 1)' 2>/dev/null; then
      command -v "$candidate"
      return 0
    fi
  done
  return 1
}

ensure_python() {
  if select_python >/dev/null 2>&1; then return; fi
  say "Python 3.10 or newer is missing; installing it with the available package manager."
  if [[ "$OS" == "Darwin" ]]; then
    command -v brew >/dev/null 2>&1 || fail "Python 3 is missing. Install Homebrew (https://brew.sh), then rerun this installer."
    brew install python
  elif command -v apt-get >/dev/null 2>&1; then
    run_as_root apt-get update
    run_as_root apt-get install -y python3 python3-venv python3-pip ca-certificates
  elif command -v dnf >/dev/null 2>&1; then
    run_as_root dnf install -y python3 python3-pip
  elif command -v pacman >/dev/null 2>&1; then
    run_as_root pacman -Sy --noconfirm python python-pip
  else
    fail "Python 3 is missing and no supported package manager (apt, dnf, pacman, Homebrew) was found."
  fi
  select_python >/dev/null || fail "Python 3.10 or newer is required; the package manager did not provide it."
}

java_major() {
  local java_bin="$1" version
  version="$("$java_bin" -version 2>&1 | sed -nE 's/.*version "([0-9]+).*/\1/p; s/.*openjdk ([0-9]+).*/\1/p' | head -n 1)"
  printf '%s' "$version"
}

is_jdk25() {
  local home="$1"
  [[ -x "$home/bin/java" && -x "$home/bin/javac" ]] || return 1
  [[ "$(java_major "$home/bin/java")" == "25" ]] || return 1
  local javac_version
  javac_version="$("$home/bin/javac" -version 2>&1 | awk '{print $2}' | cut -d. -f1)"
  [[ "$javac_version" == "25" ]]
}

detect_jdk25() {
  local candidate
  if [[ -n "${JAVA_HOME:-}" ]] && is_jdk25 "$JAVA_HOME"; then
    printf '%s' "$JAVA_HOME"; return
  fi
  if [[ "$OS" == "Darwin" && -x /usr/libexec/java_home ]]; then
    candidate="$(/usr/libexec/java_home -v 25 2>/dev/null || true)"
    if [[ -n "$candidate" ]] && is_jdk25 "$candidate"; then printf '%s' "$candidate"; return; fi
  fi
  if command -v javac >/dev/null 2>&1; then
    local javac_bin
    javac_bin="$(command -v javac)"
    if command -v readlink >/dev/null 2>&1; then
      javac_bin="$(readlink -f "$javac_bin" 2>/dev/null || printf '%s' "$javac_bin")"
    fi
    candidate="$(dirname "$(dirname "$javac_bin")")"
    if is_jdk25 "$candidate"; then printf '%s' "$candidate"; return; fi
  fi
  return 1
}

install_jdk25() {
  local destination="$JAVALAND_HOME/jdks/temurin-25"
  if is_jdk25 "$destination"; then printf '%s' "$destination"; return; fi

  say "JDK 25 not found; downloading a user-local Eclipse Temurin JDK."
  local archive="$TMP_DIR/temurin-25.tar.gz"
  local url="https://api.adoptium.net/v3/binary/latest/25/ga/$ADOPTIUM_OS/$ADOPTIUM_ARCH/jdk/hotspot/normal/eclipse"
  curl -fL --retry 3 --retry-delay 2 "$url" -o "$archive"
  local extract_dir="$TMP_DIR/temurin"
  mkdir -p "$extract_dir"
  tar -xzf "$archive" -C "$extract_dir"
  local java_path
  java_path="$(find "$extract_dir" -type f -path '*/bin/java' -print -quit)"
  [[ -n "$java_path" ]] || fail "Downloaded JDK archive did not contain bin/java."
  local extracted_home="${java_path%/bin/java}"
  [[ -x "$extracted_home/bin/javac" ]] || fail "Downloaded archive does not contain javac."
  rm -rf "$destination"
  mkdir -p "$(dirname "$destination")"
  mv "$extracted_home" "$destination"
  is_jdk25 "$destination" || fail "Downloaded JDK failed Java 25 verification."
  printf '%s' "$destination"
}

ensure_python
PYTHON_BIN="$(select_python)" || fail "Python 3.10 or newer is required."
JDK_HOME="$(detect_jdk25 || install_jdk25)"
JAVA_BIN="$JDK_HOME/bin/java"
export JAVA_HOME="$JDK_HOME"
export PATH="$JDK_HOME/bin:$PATH"
say "Using JDK 25: $JAVA_BIN"

# Reuse an existing JupyterLab installation. If it is absent, isolate a fresh
# JupyterLab installation in JavaLand's own virtual environment.
JUPYTER_BIN=""
if command -v jupyter >/dev/null 2>&1 && jupyter lab --version >/dev/null 2>&1; then
  JUPYTER_BIN="$(command -v jupyter)"
  say "Reusing JupyterLab: $JUPYTER_BIN"
else
  say "JupyterLab not found; installing it in an isolated Python virtual environment."
  VENV="$JAVALAND_HOME/venv"
  if [[ ! -x "$VENV/bin/python" ]]; then
    if ! "$PYTHON_BIN" -m venv "$VENV" 2>/dev/null; then
      if [[ "$OS" == "Linux" && -x "$(command -v apt-get || true)" ]]; then
        run_as_root apt-get update
        run_as_root apt-get install -y python3-venv
        "$PYTHON_BIN" -m venv "$VENV"
      else
        fail "Unable to create a Python virtual environment. Install the Python venv package and rerun."
      fi
    fi
  fi
  "$VENV/bin/python" -m pip install --disable-pip-version-check --upgrade pip
  "$VENV/bin/python" -m pip install --disable-pip-version-check jupyterlab
  JUPYTER_BIN="$VENV/bin/jupyter"
fi
[[ -x "$JUPYTER_BIN" ]] || fail "Jupyter executable was not found after installation."
"$JUPYTER_BIN" lab --version >/dev/null 2>&1 || fail "JupyterLab verification failed."

# Download a clean source snapshot rather than mutating a user's git checkout.
SOURCE_DIR="$TMP_DIR/source"
ARCHIVE="$TMP_DIR/javaland-source.tar.gz"
say "Downloading JavaLand source ($REF)."
curl -fL --retry 3 "https://codeload.github.com/$REPOSITORY/tar.gz/refs/heads/$REF" -o "$ARCHIVE"
mkdir -p "$SOURCE_DIR"
tar -xzf "$ARCHIVE" -C "$SOURCE_DIR" --strip-components=1
[[ -f "$SOURCE_DIR/settings.gradle.kts" && -f "$SOURCE_DIR/kernel/jupyter/build.gradle.kts" ]] || fail "Downloaded source archive is incomplete."

# Use a pinned Gradle distribution in the user cache; do not require a system Gradle.
GRADLE_HOME="$JAVALAND_HOME/cache/gradle-$GRADLE_VERSION"
GRADLE_BIN="$GRADLE_HOME/gradle-$GRADLE_VERSION/bin/gradle"
if [[ ! -x "$GRADLE_BIN" ]]; then
  say "Downloading Gradle $GRADLE_VERSION."
  GRADLE_ZIP="$TMP_DIR/gradle-$GRADLE_VERSION-bin.zip"
  GRADLE_URL="https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
  curl -fL --retry 3 "$GRADLE_URL" -o "$GRADLE_ZIP"
  curl -fL --retry 3 "$GRADLE_URL.sha256" -o "$GRADLE_ZIP.sha256"
  EXPECTED_SHA="$(awk '{print $1}' "$GRADLE_ZIP.sha256")"
  if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL_SHA="$(sha256sum "$GRADLE_ZIP" | awk '{print $1}')"
  else
    ACTUAL_SHA="$(shasum -a 256 "$GRADLE_ZIP" | awk '{print $1}')"
  fi
  [[ "$EXPECTED_SHA" == "$ACTUAL_SHA" ]] || fail "Gradle distribution checksum verification failed."
  mkdir -p "$GRADLE_HOME"
  "$PYTHON_BIN" - "$GRADLE_ZIP" "$GRADLE_HOME" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as archive:
    archive.extractall(sys.argv[2])
PY
fi
[[ -x "$GRADLE_BIN" ]] || fail "Gradle $GRADLE_VERSION installation failed."

say "Building the JavaLand compatibility kernel."
(
  cd "$SOURCE_DIR"
  JAVA_HOME="$JDK_HOME" PATH="$JDK_HOME/bin:$PATH" \
    "$GRADLE_BIN" --no-daemon --no-configuration-cache :kernel:jupyter:fatJar
)
KERNEL_JAR="$SOURCE_DIR/kernel/jupyter/build/libs/javaland-kernel.jar"
[[ -s "$KERNEL_JAR" ]] || fail "Build completed without producing $KERNEL_JAR."

say "Installing the JavaLand Jupyter kernelspec."
PATH="$(dirname "$JUPYTER_BIN"):$JDK_HOME/bin:$PATH" \
  "$PYTHON_BIN" "$SOURCE_DIR/kernel/jupyter/install.py" --user --jar "$KERNEL_JAR" --java "$JAVA_BIN"
KERNELSPECS="$("$JUPYTER_BIN" kernelspec list)"
printf '%s\n' "$KERNELSPECS"
printf '%s\n' "$KERNELSPECS" | awk '$1 == "javaland" { found=1 } END { exit !found }' \
  || fail "The javaland kernelspec was not found after installation."

cat > "$JAVALAND_HOME/env.sh" <<EOF
# Source this file to use the JavaLand-managed tools in the current shell.
export JAVALAND_HOME="$JAVALAND_HOME"
export JAVA_HOME="$JDK_HOME"
export PATH="$JDK_HOME/bin:$(dirname "$JUPYTER_BIN"):\$PATH"
EOF

say "Installation complete."
echo "  Java:       $JAVA_BIN"
echo "  JupyterLab: $JUPYTER_BIN"
echo "  Kernel:     javaland"
echo
echo "Start JupyterLab:"
echo "  source \"$JAVALAND_HOME/env.sh\""
echo "  jupyter lab"
echo
echo "The kernel uses the absolute Java executable above, so it can start even"
echo "when the JDK is not globally added to your shell PATH."

if [[ "$LAUNCH" == "true" ]]; then
  exec "$JUPYTER_BIN" lab
fi
