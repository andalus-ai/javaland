> **Migration note:** This kernel has moved from Javaland into [JavaLand](https://github.com/andalus-ai/javaland). The current code still contains legacy Javaland package names and optional AI/ML helpers; these are being separated into framework integrations. Run commands from `javaland/kernel/jupyter`.

# javaland-kernel

Standalone Jupyter kernel for the Javaland AI platform.

Uses [JJava](https://github.com/dflib/jjava)'s `BaseKernel` as a transitional Jupyter messaging adapter while JavaLand owns persistent notebook execution through the JDK JShell APIs. There is no IJava dependency and no separate server process.

## Architecture

```
Jupyter ←──ZMQ──→ KernelLauncher
                       │
                  JavaLandKernel (extends BaseKernel)
                  ├── JavaExecutionSession (JDK JShell)
                  ├── CompletionProvider (JShell sourceCodeAnalysis)
                  ├── NotebookMagicDispatcher (exact/prefix magic routing)
                  ├── NotebookMagicArgs (shared magic option parsing)
                  ├── NotebookRuntimeMagicOptions (runtime magic option parsing)
                  ├── NotebookTableMagicOptions (table/data magic option records and parsers)
                  ├── NotebookStartupScripts (preloaded helper source)
                  ├── NotebookMagicCatalog (banner, usage, help, discovery)
                  ├── NotebookRuntimeRenderer (reset, timing, environment, and class-location previews)
                  ├── NotebookHtml (shared notebook HTML escaping)
                  ├── NotebookDependencies (classpath helpers, Maven option parsing, and artifact lookup)
                  ├── NotebookDependencyRenderer (classpath and Maven preview envelopes)
                  ├── NotebookDataLoader (shared delimited file validation and loading)
                  ├── NotebookDocuments (JSON formatting, Markdown conversion, and syntax highlighting helpers)
                  ├── NotebookDocumentRenderer (JSON, Markdown, HTML, config, properties, and env file preview envelopes)
                  ├── NotebookFileMagicOptions (filesystem and archive magic option parsing)
                  ├── NotebookFiles (filesystem measurement, text preview, stats, hashes, diffs, and search helpers)
                  ├── NotebookFileRenderer (filesystem magic preview envelopes)
                  ├── NotebookArchives (ZIP/TAR listing and extraction bytes)
                  ├── NotebookArchiveRenderer (archive listing, entry, and extraction preview envelopes)
                  ├── NotebookTables (CSV/TSV parsing and stat formatting)
                  ├── NotebookPreview (plain text and HTML preview payload)
                  ├── NotebookTableRenderer (table rows, CSV/TSV, sample, sort, and filter previews)
                  ├── NotebookSummaryRenderer (schema, missing, value-count, and group-by previews)
                  ├── NotebookTableOps (sampling, sorting, and filtering helpers)
                  ├── NotebookStats (profiles, schema inference, numeric summaries, correlations, and aggregations)
                  ├── NotebookStatsRenderer (describe and correlation preview envelopes)
                  ├── NotebookCharts (notebook SVG chart rendering)
                  ├── NotebookChartRenderer (line, scatter, and histogram preview envelopes)
                  ├── TensorDisplay (HTML heatmap rendering)
                  └── Optional Aljabr libraries on the kernel classpath
```

`JavaLandKernel` owns the active kernel adapter and delegates persistent execution to `JavaExecutionSession`. Keep reusable
routing, argument parsing, runtime option parsing, table/data option parsing, file/archive option parsing, catalog, preload, runtime preview rendering, dependency parsing and lookup, dependency preview rendering, delimited data
loading, document rendering, document preview rendering, file utilities, file preview rendering, archive parsing, table parsing,
archive preview rendering, table rendering, summary rendering, stats preview rendering, chart preview rendering, table operations, profiles, schema inference, numeric stats, chart rendering, and HTML
utilities outside it so new notebook magics can evolve without turning the
kernel class back into a registry plus documentation dump.

## Native protocol launcher (migration path)

JavaLand also has an experimental launcher that uses its own connection-file
parser, JeroMQ transport, protocol coordinator, and notebook message handler.
It is intentionally separate from the installed kernelspec while protocol
parity and end-to-end interoperability are being completed.

Build the dedicated native-launcher artifact with Gradle:

```bash
./gradlew :kernel:jupyter:nativeFatJar
java -jar kernel/jupyter/build/libs/javaland-kernel-native.jar \
  /path/to/jupyter-connection.json
```

The regular `javaland-kernel.jar` remains the compatibility artifact used by
the installed kernelspec. The native launcher is packaged separately as
`javaland-kernel-native.jar`, so its entry point cannot accidentally replace
the compatibility launcher.

The launcher binds the five endpoints from the supplied Jupyter connection
file and installs a JVM shutdown hook that closes the coordinator, message
handler, and owned transport. It does not change the default kernelspec or
the existing `KernelLauncher` entry point.

The native path now has real-socket interoperability coverage for signed Shell
requests/replies, Control interrupt and shutdown, Heartbeat echo, JShell cell
execution, IOPub output, and stdin round trips. The native artifact remains opt-in until it is exercised through a real Jupyter frontend and the packaging and installation workflow is validated on supported developer environments.

### Real Jupyter frontend smoke test

The optional frontend harness uses the Python `jupyter_client` package only as a
test driver. It starts the installed native kernelspec through the same
KernelManager path used by Jupyter clients and checks the protocol end to end;
Python is not part of the JavaLand runtime or kernel artifact.

After building and installing the native kernel:

```bash
python3 -m pip install jupyter_client
python3 native_frontend_smoke.py
```

The harness verifies startup/kernel-info, Java execution and MIME results,
completion, inspection, completeness, history, and an interactive stdin
round-trip. Add `--include-interrupt` to exercise Control-channel interruption
as well. The test requires a local environment that permits TCP/ZeroMQ
connections and a JDK compatible with the built artifact.

This is an opt-in developer test, not a CI pass claim. Run it against the
native kernelspec after protocol or launcher changes; keep the native
kernelspec experimental until it passes on supported developer environments.


An isolated experimental kernelspec is now available. It installs as
`javaland-native` and does not modify the compatibility `javaland` kernel:

```bash
./gradlew :kernel:jupyter:nativeFatJar
python3 install_native.py --user --dry-run
python3 install_native.py --user
python3 doctor.py --native
```

Select **JavaLand Native (Experimental)** in Jupyter to exercise the native
protocol path. The native installer copies only
`javaland-kernel-native.jar`; the standard installer continues to resolve and
install `javaland-kernel.jar`. Both kernelspecs can coexist. The native doctor
checks the matching artifact and install directory. The normal
`doctor.py` invocation continues to inspect the compatibility kernel.

The freshness check includes the kernel, execution, protocol, and ZeroMQ
transport module sources, because all four contribute to the runnable native
artifact.

## Build & Install

```bash
# 1. Inspect the local rebuild environment
./rebuild_kernel.sh doctor

# 2. Fastest fallback: assemble a fresh standalone jar without Maven or Gradle
./rebuild_kernel.sh local-fat

# 3. Seed a writable local Maven cache from ~/.m2 when needed
./rebuild_kernel.sh seed-home-m2

# 4. Preferred when Gradle is healthy: build the standalone fat jar with Gradle
./rebuild_kernel.sh gradle-fat

# 5. Fallback: use the older Maven shaded build when Gradle is unavailable
./rebuild_kernel.sh maven

# 6. If Maven still fails offline, diagnose exactly what is missing
./rebuild_kernel.sh maven-diagnose

# 7. Inspect the install plan
cd javaland/kernel/jupyter
python3 install.py --dry-run

# 8. Verify the launcher path before opening Jupyter
python3 selftest.py

# 9. Inspect what the installed kernelspec currently points at
python3 doctor.py

# 10. If doctor reports drift, preview a safe active-kernel refresh
python3 sync_active_install.py --dry-run

# 11. Install the kernel
python3 install.py --user

# 12. Verify the kernelspec
jupyter kernelspec list
```

`rebuild_kernel.sh` keeps writable local caches under:

- `.cache/m2`
- `.cache/gradle`

That avoids relying on global cache directories when the local environment or
sandbox makes those unwritable.

The Gradle path now has a dedicated `fatJar` task that writes a standalone
`build/libs/javaland-kernel.jar`, which is also one of the installer's preferred
jar candidates.

For environments where Gradle startup or Maven resolution is the real blocker,
`build_local_standalone.sh` and `./rebuild_kernel.sh local-fat` can assemble a
fresh `build/libs/javaland-kernel.jar` directly from local source plus jars
already present in your Maven repository.

```java
import tech.kayys.javaland.ml.nn.Linear;

If the focused seed still misses parent POMs or plugin BOMs in your local
offline cache, retry with:

```bash
JAVALAND_JUPYTER_SEED_MODE=full ./rebuild_kernel.sh seed-home-m2
JAVALAND_JUPYTER_SEED_M2=true JAVALAND_JUPYTER_SEED_MODE=full ./rebuild_kernel.sh maven
```

The kernel now preloads a small default Javaland notebook import set, so a fresh
session can use these symbols without a manual import cell:

```bash
./rebuild_kernel.sh maven-diagnose
```

The installer resolves the runnable kernel jar from the standalone kernel
module. It currently checks these paths in order:

- `target/javaland-kernel.jar`
- `build/libs/javaland-kernel.jar`
- `target/original-javaland-kernel.jar`
- other `build/libs/*kernel*.jar` candidates

For safety, the installer and self-test reject stale jars by default when the
source tree is newer than the built artifact. Rebuild first if that happens.
Use `--allow-stale-jar` only when you intentionally want to test an older jar.

If you built the jar somewhere else, override it explicitly:

```bash
python3 install.py --user --jar /path/to/javaland-kernel.jar
```

You can run the same override through the startup self-test:

- `javalandHelp()`
- `javalandTensorDemo()`
- `javalandPreviewTensorDemo()`
- `javalandMetricsDemo()`
- `javalandLossCurveDemo()`
- `javalandImageDemo()`
- `javalandAudioDemo()`
- `javalandModelDemo()`
- `javalandModelSummary()`

To inspect what Jupyter will actually launch, use:

```bash
python3 doctor.py
```

That helper checks:

- whether the `javaland` kernelspec is installed
- which `kernel.json` Jupyter will resolve
- which jar the installed `argv` points at
- whether that jar is stale relative to current source
- whether the installed kernelspec is still drifting from the freshest local build

`install.py --user` now resolves the install base from `jupyter --data-dir`
instead of assuming a Linux-style `~/.local/share/jupyter`. That matters on
macOS, where the active user kernels typically live under `~/Library/Jupyter`.

If `doctor.py` finds an older copied jar or a mismatched `kernel.json`, you can
repair the active kernelspec in place with:

```bash
python3 sync_active_install.py --dry-run
python3 sync_active_install.py
```

That helper:

- targets the kernelspec Jupyter is actually resolving
- refreshes the copied `javaland-kernel.jar`
- rewrites `kernel.json` to point at the copied install-directory jar
- makes timestamped backups before replacing existing files

When `selftest.py` sees repeated random-port ZMQ bind failures, it now runs a
small localhost TCP bind probe and reports a more specific verdict:

- `environment-localhost-bind-restriction`
  - even plain Python localhost binds failed
  - this points to the current environment or sandbox rather than a normal port collision
- `jeroMQ-or-kernel-bind-boundary`
  - plain Python binds worked, but JJava/JeroMQ startup still failed
  - this points more directly at the Java-side kernel networking stack

That makes the self-test much more truthful than the earlier generic
`Address already in use` loop.

The older `../jupyter-kernel/install.sh` helper is still available, but it now
delegates to this installer.

## Usage

Open any notebook and select **JavaLand (Java 25)** as the kernel.

Cells run as plain Java snippets through JShell, so imports and variables work
the way they do in a JShell session:

```java
javalandHelp();
javalandTensorDemo().shape()[0];
javalandPreviewTensorDemo();
javalandMetricsDemo();
javalandLossCurveDemo();
javalandImageDemo();
javalandAudioDemo();
javalandModelDemo().size();
javalandModelSummary();
```

A fresh session starts with standard Java utility, filesystem, time, and math imports. ML framework APIs are not loaded by default; add the libraries and imports required by a notebook explicitly.

The kernel also supports a small starter magic layer:

- `%magics`
- `%help <magic>`
- `%reset`
- `%time <java-expression-or-cell>`
- `%timeit [-n N] <java-expression-or-cell>`
- `%classpath`
- `%pwd`
- `%cd <PATH>`
- `%ls`
- `%tree [PATH]`
- `%du [PATH]`
- `%cat <PATH>`
- `%head [-n N] <PATH>`
- `%tail [-n N] <PATH>`
- `%grep <TEXT> [PATH]`
- `%findfile <TEXT> [PATH]`
- `%wc <PATH>`
- `%diff <LEFT_PATH> <RIGHT_PATH>`
- `%zipls <PATH>`
- `%zipcat <ZIP_PATH> <ENTRY_PATH>`
- `%tarls <PATH>`
- `%tarcat <TAR_PATH> <ENTRY_PATH>`
- `%extract [--dry-run] <ARCHIVE_PATH> <ENTRY_PATH> [OUT_PATH]`
- `%sha256 <PATH>`
- `%json <PATH>`
- `%csv [-n N] [--profile] <PATH>`
- `%tsv [-n N] [--profile] <PATH>`
- `%sample [--tsv] [-n N] [--seed S] <PATH>`
- `%sort [--tsv] [-n N] [--desc] <PATH> <COLUMN>`
- `%filter [--tsv] [-n N] <PATH> <COLUMN> <OP> [VALUE]`
- `%describe [--tsv] <PATH>`
- `%schema [--tsv] <PATH>`
- `%missing [--tsv] <PATH>`
- `%valuecounts [--tsv] [--top N] <PATH> <COLUMN>`
- `%groupby [--tsv] <PATH> <GROUP_COLUMN> [VALUE_COLUMN] [AGG]`
- `%corr [--tsv] [--heatmap] <PATH>`
- `%scatter [--tsv] <PATH> <X_COLUMN> <Y_COLUMN>`
- `%lineplot [--tsv] <PATH> <X_COLUMN> <Y_COLUMN>`
- `%hist [--tsv] [--bins N] <PATH> <COLUMN>`
- `%md <PATH>`
- `%html <PATH>`
- `%yaml <PATH>`
- `%toml <PATH>`
- `%xml <PATH>`
- `%ini <PATH>`
- `%properties <PATH>`
- `%envfile <PATH>`
- `%env <NAME>`
- `%addjar <PATH>`
- `%maven <G:A:V>`
- `%deps`
- `%whichclass <FQCN>`

Example:

```java
%magics
%help %reset
%help %cd
%help %tree
%help %du
%help %cat
%help %head
%help %tail
%help %grep
%help %findfile
%help %wc
%help %diff
%help %zipls
%help %zipcat
%help %tarls
%help %tarcat
%help %extract
%help %sha256
%help %json
%help %csv
%help %tsv
%help %sample
%help %sort
%help %filter
%help %describe
%help %schema
%help %missing
%help %valuecounts
%help %groupby
%help %corr
%help %scatter
%help %lineplot
%help %hist
%help %md
%help %html
%help %yaml
%help %toml
%help %xml
%help %ini
%help %properties
%help %envfile
%help %maven
%reset
%time javalandLossCurveDemo()
%timeit -n 3 javalandLossCurveDemo()
%classpath
%pwd
%cd ..
%ls
%tree
%du .
%cat README.md
%head -n 5 README.md
%tail -n 5 README.md
%grep Javaland README.md
%findfile README .
%wc README.md
%diff baseline.yaml current.yaml
%zipls bundle.zip
%zipcat bundle.zip nested/report.txt
%tarls bundle.tar.gz
%tarcat bundle.tar.gz nested/report.txt
%extract --dry-run bundle.tar.gz nested/report.txt extracted/report.txt
%extract bundle.tar.gz nested/report.txt extracted/report.txt
%sha256 bundle.tar.gz
%json config.json
%csv -n 20 --profile data.csv
%tsv -n 20 --profile data.tsv
%sample -n 5 --seed 42 data.csv
%sample --tsv -n 5 metrics.tsv
%sort -n 10 --desc data.csv score
%sort --tsv -n 10 metrics.tsv latency
%filter -n 10 data.csv score >= 0.8
%filter --tsv metrics.tsv status == ok
%describe data.csv
%describe --tsv metrics.tsv
%schema data.csv
%schema --tsv metrics.tsv
%missing data.csv
%missing --tsv metrics.tsv
%valuecounts data.csv label
%valuecounts --tsv --top 10 metrics.tsv status
%groupby data.csv label
%groupby data.csv label score mean
%groupby --tsv metrics.tsv status latency sum
%corr data.csv
%corr --tsv metrics.tsv
%corr --heatmap data.csv
%scatter data.csv weight height
%scatter --tsv metrics.tsv step accuracy
%lineplot data.csv epoch loss
%lineplot --tsv metrics.tsv step accuracy
%hist --bins 12 data.csv loss
%hist --tsv --bins 12 metrics.tsv accuracy
%md README.md
%html report.html
%yaml config.yaml
%toml config.toml
%xml config.xml
%ini config.ini
%properties app.properties
%envfile .env
%env PATH
%addjar /absolute/path/to/local-lib.jar
%maven tech.kayys.javaland:javaland-ml-autograd:0.1.0-SNAPSHOT
%deps
%whichclass tech.kayys.javaland.ml.autograd.GradTensor
%maven --explain definitely.missing:artifact:0.0.1
%maven --allow-remote definitely.missing:artifact:0.0.1
%maven --allow-remote --fetch definitely.missing:artifact:0.0.1
```

`%reset` clears notebook variables, declarations, and dynamic dependency loads
from `%addjar` / `%maven`, then reloads the default Javaland imports and helpers
into a fresh JShell session.

`%cd <PATH>` changes the notebook working directory used by `%pwd` and `%ls`.
Relative paths resolve from the current notebook directory.

`%tree [PATH]` shows a shallow directory tree for the current notebook
directory or one target path.

`%du [PATH]` summarizes file count, directory count, and total bytes for the
current notebook directory or one target path. Directory scans are capped to
keep notebook output responsive.

`%cat <PATH>` previews a UTF-8 text file from the current notebook directory or
one target path, with truncation for larger files.

`%head [-n N] <PATH>` previews the first lines of a UTF-8 text file when you
want a more focused view than `%cat`.

`%tail [-n N] <PATH>` previews the last lines of a UTF-8 text file, which is
especially useful for logs and generated outputs.

`%grep <TEXT> [PATH]` searches for plain text in one file or in a shallow
directory tree from the notebook.

`%findfile <TEXT> [PATH]` searches file and directory names by path fragment
from the notebook.

`%wc <PATH>` shows line, word, character, and byte counts for one text file
before you decide how to preview it.

`%diff <LEFT_PATH> <RIGHT_PATH>` shows a lightweight line diff for two UTF-8
text files, which is useful for configs and generated report artifacts.

`%zipls <PATH>` lists entries inside a zip archive so packaged bundles and
generated artifacts can be inspected without unpacking them first.

`%zipcat <ZIP_PATH> <ENTRY_PATH>` previews one UTF-8 text entry from a zip
archive after `%zipls` helps you find the bundled file you want.

`%tarls <PATH>` lists entries inside a tar or tar.gz archive so packaged
outputs can be inspected from the notebook without unpacking them first.

`%tarcat <TAR_PATH> <ENTRY_PATH>` previews one UTF-8 text entry from a tar or
tar.gz archive after `%tarls` helps you find the bundled file you want.

`%extract [--dry-run] <ARCHIVE_PATH> <ENTRY_PATH> [OUT_PATH]` extracts one zip
or tar entry into the notebook working directory. Use `--dry-run` first to
check the planned output path without writing.

`%sha256 <PATH>` computes a file SHA-256 digest for verifying archives,
extracted artifacts, and generated outputs.

`%json <PATH>` pretty-prints one JSON file for easier notebook-side inspection
of configs and report artifacts.

`%csv [-n N] [--profile] <PATH>` previews a CSV file as a dataframe-style
notebook table for quick tabular artifact inspection. Use `-n` to control the
preview row count and `--profile` to add column-level non-empty, missing, and
numeric summary stats.

`%tsv [-n N] [--profile] <PATH>` previews a TSV file with the same
dataframe-style table and optional profile workflow.

`%sample [--tsv] [-n N] [--seed S] <PATH>` samples random rows from a CSV or
TSV file. Use `-n` to control sample size and `--seed` for reproducible
notebook output.

`%sort [--tsv] [-n N] [--desc] <PATH> <COLUMN>` previews rows sorted by one
CSV or TSV column. Numeric columns are sorted numerically when possible, and
blank values stay at the end for quick top/bottom checks.

`%filter [--tsv] [-n N] <PATH> <COLUMN> <OP> [VALUE]` previews rows matching
one CSV or TSV column predicate. Supported operators include `==`, `!=`, `>`,
`>=`, `<`, `<=`, `contains`, `starts`, `ends`, `blank`, and `notblank`;
numeric comparisons only match finite numeric cells.

`%describe [--tsv] <PATH>` summarizes numeric columns with count, missing,
mean, standard deviation, min, p25, median, p75, and max.

`%schema [--tsv] <PATH>` infers lightweight column types from CSV or TSV data:
empty, boolean, integer, decimal, date, datetime, or text. Output includes
non-empty count, missing count, missing percent, and example values.

`%missing [--tsv] <PATH>` summarizes blank cells by CSV or TSV column with
missing count, present count, missing percent, and an inline SVG missingness bar
chart.

`%valuecounts [--tsv] [--top N] <PATH> <COLUMN>` counts distinct values in a
CSV or TSV column, including blank cells as `(blank)`. Output includes counts,
percentages, and an inline SVG bar chart for the top values.

`%groupby [--tsv] <PATH> <GROUP_COLUMN> [VALUE_COLUMN] [AGG]` summarizes
groups in CSV or TSV data. Without `VALUE_COLUMN`, it reports row counts per
group; with `VALUE_COLUMN`, it defaults to `mean` and supports `count`, `sum`,
`mean`, `min`, and `max`.

`%corr [--tsv] [--heatmap] <PATH>` shows a Pearson correlation matrix for
numeric CSV or TSV columns. Correlations are computed pairwise from rows where
both columns are numeric. Use `--heatmap` to add an inline SVG heatmap above
the matrix table.

`%scatter [--tsv] <PATH> <X_COLUMN> <Y_COLUMN>` renders a quick inline SVG
scatter plot from paired numeric CSV or TSV columns. Rows with blank or
non-numeric values in either column are skipped and reported.

`%lineplot [--tsv] <PATH> <X_COLUMN> <Y_COLUMN>` renders a quick inline SVG
line plot from a CSV or TSV file. The X column is used for labels and the Y
column must contain numeric values.

`%hist [--tsv] [--bins N] <PATH> <COLUMN>` renders a quick inline SVG
histogram from a numeric CSV or TSV column. Non-numeric and blank values are
skipped and reported.

`%md <PATH>` previews a Markdown file as rich notebook HTML while keeping the
original markdown in plain text output.

`%html <PATH>` previews a saved HTML file directly in notebook HTML output
while keeping the original source in plain text.

`%yaml <PATH>` previews a YAML file with notebook-friendly formatting while
keeping the original source in plain text.

`%toml <PATH>` previews a TOML file with notebook-friendly formatting while
keeping the original source in plain text.

`%xml <PATH>` previews an XML file with notebook-friendly formatting while
keeping the original source in plain text.

`%ini <PATH>` previews an INI file with notebook-friendly formatting while
keeping the original source in plain text.

`%properties <PATH>` previews a Java `.properties` file as notebook-side
key/value entries.

`%envfile <PATH>` previews a `.env`-style config file as notebook-side
key/value entries while ignoring comments and blank lines.

`%maven` currently resolves from local caches only:

- `~/.m2/repository`
- Gradle module cache under `~/.gradle/caches/modules-2/files-2.1`

If an artifact is missing:

- `%maven --explain ...` shows the exact local paths the kernel searched
- `%maven --allow-remote ...` prints the recommended `mvn dependency:get` command and the retry command, but does not perform network resolution inside the kernel
- `%maven --allow-remote --fetch ...` is the explicit remote-fetch path, but it is disabled by default unless `JAVALAND_JUPYTER_ENABLE_REMOTE_MAVEN=true` is set in the notebook environment

The notebook renderer now also recognizes simple metrics/data-exploration shapes:

- `GradTensor` and current core tensors with:
  - shape, dtype, device
  - min/max/sample values
  - small 2D heatmap preview
- `Map<?, ?>` as a key/value record table
- `List<Map<?, ?>>` as a lightweight metrics/data table
- `NotebookLineChart` as an inline SVG line chart for notebook metrics like loss curves
- `BufferedImage` as an inline PNG preview
- `NotebookAudioClip` as an inline WAV audio preview

## Java execution session API

The kernel delegates persistent JShell ownership to
`tech.kayys.javaland.runtime.JavaExecutionSession`. This API has no Jupyter
protocol types and can be reused by other JavaLand adapters:

```java
try (var session = JavaExecutionSession.create()) {
    session.eval("var answer = 40;");
    Object result = session.eval("answer + 2");
    System.out.println(result);
}
```

The session owns evaluation, compiler/startup configuration, classpath updates,
interrupt, and shutdown. Jupyter-specific completion and message handling stay
in the kernel adapter. The default session uses standard Java imports; custom
startup source and compiler options are available through the overloaded
`create(startupScript, compilerOptions...)` factory.

## JVM options

Edit `kernel.json` (in the installed kernelspec directory) to tune memory:

```json
"-Xmx8g",
"-XX:MaxDirectMemorySize=4g"
```

## License

Apache 2.0


## Real Jupyter frontend smoke test

The optional frontend harness uses the public Jupyter client API to launch an
installed kernelspec and exercise it as a notebook frontend would. It is a
test-only Python dependency and is not included in the Java runtime or kernel
artifact.

After building and installing the experimental native kernelspec:

```bash
python3 -m pip install -r requirements-native-smoke.txt
python3 native_frontend_smoke.py
```

The default kernel name is `javaland-native`. Use
`--kernel-name javaland` to test the compatibility kernel, or
`--timeout-secs 60` on slower machines. The default checks cover startup,
kernel info, Java cell execution, stdout/result IOPub messages, completion,
inspection, input history, stdin request/reply, and Control-channel shutdown.
Use `--skip-stdin` when running in a frontend environment that cannot service
stdin requests. Add `--include-interrupt` to exercise Control-channel
interruption as well.

The harness requires an installed kernelspec and a locally built runnable JAR.
It does not download dependencies or alter the installed kernelspec.
