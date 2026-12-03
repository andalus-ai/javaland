package tech.kayys.javaland.runtime;

import jdk.jshell.JShell;
import jdk.jshell.Snippet;
import jdk.jshell.SnippetEvent;
import jdk.jshell.SourceCodeAnalysis;
import jdk.jshell.VarSnippet;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns one persistent Java execution session, independently of any notebook protocol.
 *
 * <p>All session operations are serialized because {@link JShell} is not thread-safe.
 * {@link #interrupt()} is intentionally lock-free so it can stop an evaluation running
 * on another thread.</p>
 */
public final class JavaExecutionSession implements AutoCloseable {
    private static final String DEFAULT_STARTUP_SCRIPT = String.join("\n",
            "import java.util.*;",
            "import java.nio.file.*;",
            "import java.time.*;",
            "import java.math.*;");

    private final JShell shell;
    private final AtomicBoolean closed = new AtomicBoolean();

    private JavaExecutionSession(String startupScript, InputStream input, OutputStream output, OutputStream error, String... compilerOptions) {
        this.shell = JShell.builder()
                .in(Objects.requireNonNull(input, "input must not be null"))
                .out(new PrintStream(output, true, StandardCharsets.UTF_8))
                .err(new PrintStream(error, true, StandardCharsets.UTF_8))
                .compilerOptions(compilerOptions)
                .build();
        try {
            evaluateSource(startupScript);
        } catch (RuntimeException failure) {
            shell.close();
            throw failure;
        }
    }

    /** Creates a session with JavaLand's standard Java imports and compiler defaults. */
    public static JavaExecutionSession create() {
        return create(System.in, System.out, System.err);
    }

    /**
     * Creates a standard session whose snippet output is routed to caller-owned streams.
     * The streams are not closed by the session.
     */
    public static JavaExecutionSession create(OutputStream output, OutputStream error) {
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(error, "error must not be null");
        return create(System.in, output, error);
    }

    /**
     * Creates a standard session with caller-owned input, output and error streams.
     * The session does not close any of the supplied streams.
     */
    public static JavaExecutionSession create(
            InputStream input, OutputStream output, OutputStream error) {
        Objects.requireNonNull(input, "input must not be null");
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(error, "error must not be null");
        return new JavaExecutionSession(DEFAULT_STARTUP_SCRIPT, input, output, error,
                "--enable-preview",
                "--source", Integer.toString(Runtime.version().feature()),
                "--add-modules=jdk.incubator.vector");
    }

    /** Creates a standard session with caller-owned input and process-default output streams. */
    public static JavaExecutionSession create(InputStream input) {
        return create(input, System.out, System.err);
    }

    /** Creates a session with explicit startup source and JShell compiler options. */
    public static JavaExecutionSession create(String startupScript, String... compilerOptions) {
        Objects.requireNonNull(startupScript, "startupScript must not be null");
        Objects.requireNonNull(compilerOptions, "compilerOptions must not be null");
        return new JavaExecutionSession(startupScript, System.in, System.out, System.err, compilerOptions.clone());
    }

    /** Evaluates one or more complete snippets in the persistent session. */
    public synchronized Object eval(String source) throws Exception {
        ensureOpen();
        Objects.requireNonNull(source, "source must not be null");
        return evaluateSource(source);
    }

    /**
     * Evaluates a single Java expression through a caller-provided display receiver.
     *
     * <p>The expression itself executes in JShell's execution process, allowing the
     * receiver to render the original Java object before JShell reduces its result
     * to a display string. Non-expression cells are left untouched and return null.</p>
     *
     * @param source one Java expression
     * @param displayReceiver JShell variable exposing {@code displayValue(Supplier)}
     * @return the receiver's result, or null when the source is not one expression
     */
    public synchronized Object evalExpression(String source, String displayReceiver) throws Exception {
        ensureOpen();
        Objects.requireNonNull(source, "source must not be null");
        if (displayReceiver == null || displayReceiver.isBlank()) {
            throw new IllegalArgumentException("displayReceiver must not be blank");
        }

        List<Snippet> snippets = shell.sourceCodeAnalysis().sourceToSnippets(source);
        if (snippets.size() != 1
                || !(snippets.getFirst() instanceof VarSnippet variable)
                || variable.subKind() != Snippet.SubKind.TEMP_VAR_EXPRESSION_SUBKIND) {
            return null;
        }

        String expression = snippets.getFirst().source().strip();
        if (expression.endsWith(";")) {
            expression = expression.substring(0, expression.length() - 1).stripTrailing();
        }
        if (expression.isBlank()) {
            return null;
        }
        return evaluateSource(displayReceiver + ".displayValue(() -> (" + expression + "));");
    }

    /** Returns the Jupyter completeness token for the supplied source. */
    public synchronized String isComplete(String source) {
        ensureOpen();
        Objects.requireNonNull(source, "source must not be null");
        return isSourceComplete(source) ? "complete" : "incomplete";
    }

    /**
     * Computes context-aware completions against the current persistent JShell state.
     *
     * @param source source text up to the editor cursor
     * @param cursor cursor offset in Java UTF-16 code units
     * @return replacement start offset and candidate continuations
     */
    public synchronized CompletionResult complete(String source, int cursor) {
        ensureOpen();
        Objects.requireNonNull(source, "source must not be null");
        if (cursor < 0 || cursor > source.length()) {
            throw new IllegalArgumentException("cursor must be between 0 and source length");
        }
        int[] anchor = new int[1];
        List<String> matches = shell.sourceCodeAnalysis()
                .completionSuggestions(source, cursor, anchor)
                .stream()
                .map(SourceCodeAnalysis.Suggestion::continuation)
                .distinct()
                .sorted()
                .limit(100)
                .toList();
        return new CompletionResult(Math.max(0, Math.min(anchor[0], cursor)), matches);
    }

    /**
     * Looks up signatures and, when requested, Javadoc for the symbol at the cursor.
     * This is a source-analysis operation; it never evaluates the supplied code.
     */
    public synchronized List<InspectionEntry> inspect(
            String source, int cursor, boolean includeJavadoc) {
        ensureOpen();
        Objects.requireNonNull(source, "source must not be null");
        if (cursor < 0 || cursor > source.length()) {
            throw new IllegalArgumentException("cursor must be between 0 and source length");
        }
        List<InspectionEntry> entries = documentationAt(source, cursor, includeJavadoc);
        if (!entries.isEmpty() || cursor == 0
                || !Character.isJavaIdentifierPart(source.charAt(cursor - 1))) {
            return entries;
        }

        // JShell exposes method documentation in invocation context. Editors usually
        // request inspection on the bare method name, so synthesize the opening
        // parenthesis in the analysis-only source while preserving the user's input.
        String invocation = source.substring(0, cursor) + "(" + source.substring(cursor);
        return documentationAt(invocation, cursor + 1, includeJavadoc);
    }

    private List<InspectionEntry> documentationAt(
            String source, int cursor, boolean includeJavadoc) {
        return shell.sourceCodeAnalysis()
                .documentation(source, cursor, includeJavadoc)
                .stream()
                .map(documentation -> new InspectionEntry(
                        documentation.signature(), documentation.javadoc()))
                .toList();
    }

    /** One JShell documentation candidate, including optional Javadoc. */
    public record InspectionEntry(String signature, String javadoc) {
        public InspectionEntry {
            signature = Objects.requireNonNull(signature, "signature must not be null");
        }
    }

    /** Result of a context-aware source completion query. */
    public record CompletionResult(int cursorStart, List<String> matches) {
        public CompletionResult {
            if (cursorStart < 0) {
                throw new IllegalArgumentException("cursorStart must not be negative");
            }
            matches = List.copyOf(Objects.requireNonNull(matches, "matches must not be null"));
        }
    }

    /** Attempts to stop user code currently executing in this session. */
    public void interrupt() {
        if (!closed.get()) {
            shell.stop();
        }
    }

    /**
     * Exposes the JDK JShell instance for advanced integrations.
     * Callers must not access it concurrently with session operations.
     */
    public synchronized JShell shell() {
        ensureOpen();
        return shell;
    }

    /** Adds a JAR or directory to the active JShell class path. */
    public synchronized void addToClasspath(String path) {
        ensureOpen();
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
        shell.addToClasspath(path);
    }

    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            shell.stop();
            synchronized (this) {
                shell.close();
            }
        }
    }

    private Object evaluateSource(String source) {
        String remaining = source;
        Object lastValue = null;

        while (!remaining.isBlank()) {
            var completion = shell.sourceCodeAnalysis().analyzeCompletion(remaining);
            if (!completion.completeness().isComplete()) {
                throw new IllegalArgumentException("Incomplete Java source");
            }

            String snippetSource = completion.source();
            if (snippetSource.isBlank()) {
                break;
            }

            List<SnippetEvent> events = shell.eval(snippetSource);
            for (SnippetEvent event : events) {
                if (event.status() == Snippet.Status.REJECTED) {
                    String diagnostics = shell.diagnostics(event.snippet())
                            .map(diagnostic -> diagnostic.getMessage(java.util.Locale.ROOT))
                            .reduce((left, right) -> left + System.lineSeparator() + right)
                            .orElse("Java snippet was rejected");
                    throw new IllegalArgumentException(diagnostics);
                }
                if (event.exception() != null) {
                    throw new IllegalStateException("Java snippet execution failed", event.exception());
                }
                if (isExpressionValue(event.snippet()) && event.value() != null) {
                    lastValue = event.value();
                }
            }
            remaining = completion.remaining();
        }
        return normalizeExpressionValue(lastValue);
    }

    /**
     * JShell exposes expression results as display strings. String values are
     * represented as quoted Java literals (for example, \"hello\"). Convert
     * those literals back to their underlying text before exposing the runtime
     * result to SDK and notebook adapters.
     */
    private Object normalizeExpressionValue(Object value) {
        if (!(value instanceof String text) || text.length() < 2
                || text.charAt(0) != '"' || text.charAt(text.length() - 1) != '"') {
            return value;
        }
        try {
            return text.substring(1, text.length() - 1).translateEscapes();
        } catch (IllegalArgumentException malformedEscape) {
            // Preserve JShell's original representation rather than corrupting
            // a value if a future JDK changes its display escaping.
            return value;
        }
    }

    private boolean isExpressionValue(Snippet snippet) {
        return switch (snippet.subKind()) {
            case TEMP_VAR_EXPRESSION_SUBKIND,
                    VAR_VALUE_SUBKIND,
                    ASSIGNMENT_SUBKIND,
                    OTHER_EXPRESSION_SUBKIND -> true;
            default -> false;
        };
    }

    private boolean isSourceComplete(String source) {
        String remaining = source;
        while (!remaining.isBlank()) {
            var completion = shell.sourceCodeAnalysis().analyzeCompletion(remaining);
            if (!completion.completeness().isComplete()) {
                return false;
            }
            if (completion.source().isBlank()) {
                return true;
            }
            remaining = completion.remaining();
        }
        return true;
    }

    private void ensureOpen() {
        if (closed.get()) {
            throw new IllegalStateException("Java execution session is closed");
        }
    }
}
