package tech.kayys.javaland.runtime;

import jdk.jshell.JShell;
import jdk.jshell.SnippetEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Temporary CI diagnostic for JShell's remote execution behavior on the supported JDK.
 * Fails with the captured report because Gradle/JUnit otherwise hides passing-test stdout.
 */
class JShellEventDiagnosticTest {
    @Test
    void reportsRawJshellExecutionEvents() {
        StringBuilder report = new StringBuilder()
                .append("JAVA_VERSION=").append(Runtime.version()).append(System.lineSeparator());
        report("default", JShell.builder().build(), report);
        report("javaland-options", JShell.builder()
                .compilerOptions("--enable-preview", "--source",
                        Integer.toString(Runtime.version().feature()),
                        "--add-modules=jdk.incubator.vector")
                .build(), report);
        throw new AssertionError("JShell diagnostic report (intentional):\n" + report);
    }

    private static void report(String label, JShell shell, StringBuilder report) {
        try (shell) {
            List<SnippetEvent> declaration = shell.eval("int diagnosticBase = 40;");
            dump(label + "/declaration", declaration, report);
            List<SnippetEvent> expression = shell.eval("diagnosticBase + 2");
            dump(label + "/expression", expression, report);
            List<SnippetEvent> output = shell.eval("System.out.println(\"JAVALAND_JSHELL_OUTPUT\")");
            dump(label + "/output", output, report);
            report.append(label).append("/variables=")
                    .append(shell.variables().map(variable -> variable.name() + ":" + variable.typeName()).toList())
                    .append(System.lineSeparator());
        }
    }

    private static void dump(String label, List<SnippetEvent> events, StringBuilder report) {
        report.append(label).append("/event-count=").append(events.size()).append(System.lineSeparator());
        for (SnippetEvent event : events) {
            report.append(label).append("/event status=").append(event.status())
                    .append(", previous=").append(event.previousStatus())
                    .append(", kind=").append(event.snippet().kind())
                    .append(", value=").append(event.value())
                    .append(", exception=").append(event.exception())
                    .append(System.lineSeparator());
        }
    }
}
