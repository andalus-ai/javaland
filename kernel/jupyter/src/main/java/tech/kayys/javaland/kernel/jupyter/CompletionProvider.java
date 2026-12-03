package tech.kayys.javaland.kernel.jupyter;

import org.dflib.jjava.jupyter.kernel.ReplacementOptions;
import tech.kayys.javaland.runtime.JavaExecutionSession;

import java.util.Objects;

/**
 * Adapts the protocol-neutral execution session's completion result to the
 * Jupyter kernel API.
 */
public final class CompletionProvider {

    private final JavaExecutionSession session;

    public CompletionProvider(JavaExecutionSession session) {
        this.session = Objects.requireNonNull(session, "session must not be null");
    }

    public ReplacementOptions complete(String code, int cursor) {
        JavaExecutionSession.CompletionResult result = session.complete(code, cursor);
        return result.matches().isEmpty()
                ? null
                : new ReplacementOptions(result.matches(), result.cursorStart(), cursor);
    }
}
