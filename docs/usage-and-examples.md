# Usage and examples

JavaLand cells are Java snippets evaluated in a persistent JShell session. Imports, variables, and declarations remain available in later cells until reset or restart.

## First cells

Cell 1:

~~~java
import java.util.stream.IntStream;
int[] values = IntStream.rangeClosed(1, 5).toArray();
~~~

Cell 2:

~~~java
int sum = IntStream.of(values).sum();
sum
~~~

## Standard Java APIs

~~~java
import java.util.List;
record Task(String title, boolean done) {}
var tasks = List.of(new Task("Read architecture", true), new Task("Try JavaLand", false));
tasks.stream().filter(task -> !task.done()).map(Task::title).toList()
~~~

## Output

~~~java
System.out.println("stdout from this cell");
System.err.println("diagnostic from this cell");
~~~

Output is captured and published as Jupyter stream events. Current capture is buffered and emitted after evaluation; it is not live streaming.

## Interactive stdin

~~~java
var line = new java.util.Scanner(System.in).nextLine();
"Received: " + line
~~~

The frontend receives a Jupyter input prompt. Enter a line to resume evaluation. Password-mode Console.readPassword() is not supported yet.

## Rich display

The kernel exposes a session-scoped notebookDisplay bridge:

~~~java
notebookDisplay.display(java.util.Map.of(
    "text/plain", "JavaLand rich output",
    "text/html", "<strong>Rendered in the notebook</strong>"
));
~~~

A display identifier can be used for updates:

~~~java
var displayId = notebookDisplay.display(java.util.Map.of("text/plain", "initial value"));
notebookDisplay.update(displayId, java.util.Map.of("text/plain", "updated value"));
~~~

Use MIME values supported by the frontend. Sanitize untrusted HTML.

## Notebook magics

Discover the current magic set in a running compatibility kernel:

~~~text
%magics
%help %time
%help %maven
~~~

Examples:

~~~text
%pwd
%ls
%time 1 + 1
%timeit -n 3 Math.sqrt(144)
%classpath
%addjar /absolute/path/to/library.jar
%maven group:artifact:version
%deps
%whichclass java.lang.String
~~~

File/data helpers include %cat, %head, %tail, %grep, %findfile, %csv, %tsv, %schema, %describe, %missing, %groupby, %corr, %scatter, %lineplot, and %hist. Discover exact options with %help <magic>; see the [Jupyter kernel guide](../kernel/jupyter/README.md).

## Optional display extensions

Frameworks and applications can provide custom MIME renderers without becoming kernel dependencies. See [extension development](extensions.md) for the `NotebookDisplayProvider` SPI and the `JAVALAND_EXTENSIONS` startup setting.

## Dependency loading

~~~text
%addjar /path/to/local-library.jar
%maven org.example:example-library:1.2.3
%deps
~~~

Remote Maven fetching is opt-in. Prefer reproducible project builds or JBang dependency declarations for shareable notebooks over machine-local caches.

## Reusable execution API outside Jupyter

~~~java
import tech.kayys.javaland.runtime.JavaExecutionSession;

try (var session = JavaExecutionSession.create()) {
    session.eval("int base = 40;");
    Object answer = session.eval("base + 2");
    System.out.println(answer);
}
~~~

The public execution API is independent of Jupyter protocol types. See [runtime execution](../runtime/execution/README.md).

## Optional integrations

JavaLand does not require Aljabr, AQLI, or Tafkir. Add their libraries and adapters only when needed: Aljabr for tensors/models/compute; AQLI for inference/serving; Tafkir for training/adaptation. Keep dependency versions explicit for reproducibility.
