package tech.kayys.javaland.kernel.api.display;

/**
 * Service-provider interface for rendering application or framework values in
 * JavaLand notebooks without adding those frameworks to the kernel itself.
 *
 * <p>Register implementations with
 * {@code META-INF/services/tech.kayys.javaland.kernel.jupyter.spi.NotebookDisplayProvider}.
 * Provider methods should be deterministic, fast, and side-effect free. Providers
 * are discovered once when the kernel process starts.</p>
 */
public interface NotebookDisplayProvider {

    /** Stable identifier used for diagnostics and duplicate detection. */
    String id();

    /** Higher values are considered before lower values. */
    default int priority() {
        return 0;
    }

    /** Returns whether this provider can render the supplied value. */
    boolean supports(Object value);

    /** Creates a MIME bundle for a value accepted by {@link #supports(Object)}. */
    NotebookDisplay render(Object value);
}
