package tech.kayys.javaland.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;

import jdk.jshell.JShell;
import jdk.jshell.SnippetEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Temporary CI diagnostic for JShell's remote execution behavior on the supported JDK.
 * Emits event metadata without changing the execution runtime.
 */
class JShellEventDiagnosticTest {
    @Test
    void reportsRawJshellExecutionEvents() {
        System.out.println("JAVA_VERSION=" + Runtime.version());
        report("default", JShell.builder().build());
        report("javaland-options", JShell.builder()
                .compilerOptions("--enable-preview", "--source",
                        Integer.toString(Runtime.version().feature()),
                        "--add-modules=jdk.incubator.vector")
                .build());
    }

    private static void report(String label, JShell shell) {
        try (shell) {
            List<SnippetEvent> declaration = shell.eval("int diagnosticBase = 40;");
            dump(label + "/declaration", declaration);
            List<SnippetEvent> expression = shell.eval("diagnosticBase + 2");
            dump(label + "/expression", expression);
            List<SnippetEvent> output = shell.eval("System.out.println(\"JAVALAND_JSHELL_OUTPUT\")");
            dump(label + "/output", output);
            System.out.println(label + "/variables=" + shell.variables()
                    .map(variable -> variable.name() + ":" + variable.typeName()).toList());
        }
    }

    private static void dump(String label, List<SnippetEvent> events) {
        System.out.println(label + "/event-count=" + events.size());
        for (SnippetEvent event : events) {
            System.out.println(label + "/event status=" + event.status()
                    + ", previous=" + event.previousStatus()
                    + ", kind=" + event.snippet().kind()
                    + ", value=" + event.value()
                    + ", exception=" + event.exception());
        }
    }
}
