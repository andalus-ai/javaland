package tech.kayys.javaland.kernel.jupyter;

public final class NotebookHtml {

    private NotebookHtml() {
    }

    public static String escape(String value) {
        return escapeText(value)
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    public static String escapeText(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
