package tech.kayys.javaland.kernel.jupyter.transport;

/**
 * Opt-in diagnostics for the experimental native Jupyter protocol path.
 *
 * <p>Enable with JAVALAND_JUPYTER_DEBUG=1 or -Djavaland.jupyter.debug=true.
 * Messages go to stderr so notebook stdout and protocol streams remain untouched.</p>
 */
public final class JupyterDiagnostics {
    private static final boolean ENABLED =
            Boolean.getBoolean("javaland.jupyter.debug")
                    || "1".equals(System.getenv("JAVALAND_JUPYTER_DEBUG"))
                    || "true".equalsIgnoreCase(System.getenv("JAVALAND_JUPYTER_DEBUG"));

    private JupyterDiagnostics() {
    }

    public static void log(String message, Object... arguments) {
        if (ENABLED) {
            System.err.printf("[JavaLand Jupyter] " + message + "%n", arguments);
        }
    }

    /** Logs a failure and its stack trace only when opt-in diagnostics are enabled. */
    public static void logFailure(String message, Throwable failure) {
        if (ENABLED) {
            System.err.printf("[JavaLand Jupyter] %s: %s%n", message, failure);
            failure.printStackTrace(System.err);
        }
    }
}
