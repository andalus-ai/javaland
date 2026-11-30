# JavaLand Execution Runtime

The :runtime:execution module provides JavaLand's reusable Java execution-session API.

## Public API

tech.kayys.javaland.runtime.JavaExecutionSession owns one persistent JDK JShell session:

- Evaluate Java snippets across cells.
- Check source completeness using JShell source analysis.
- Configure startup source and compiler options.
- Add JARs or directories to the active class path.
- Interrupt evaluation and close the session.
- Expose JDK JShell source analysis for editor features such as completion and documentation inspection.

~~~java
try (var session = JavaExecutionSession.create()) {
    session.eval("int answer = 40;");
    Object result = session.eval("answer + 2");
    System.out.println(result);
}
~~~

## Implementation and dependencies

The execution engine uses the JDK jdk.jshell API directly. This module has no JJava dependency and no project dependency on :kernel:jupyter. It can be consumed by other JavaLand runtimes and tools without adopting Jupyter protocol.

Both the compatibility kernel facade and the experimental native message handler delegate Java evaluation to this module. Jupyter-specific message handling and transport remain in their respective adapter modules.

Session operations are serialized because JShell is not thread-safe. Interruption is callable from another thread and delegates to JShell stop semantics.

## Build

~~~bash
./gradlew :runtime:execution:test :runtime:execution:build
~~~

Requires JDK 25.
