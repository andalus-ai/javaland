package tech.kayys.javaland.jupyter;

/** Transitional facade for the shared notebook HTML escaping implementation. */
final class NotebookHtml {
    private NotebookHtml() {
    }

    static String escape(String value) {
        return tech.kayys.javaland.kernel.jupyter.NotebookHtml.escape(value);
    }

    static String escapeText(String value) {
        return tech.kayys.javaland.kernel.jupyter.NotebookHtml.escapeText(value);
    }
}
