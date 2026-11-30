package tech.kayys.javaland.kernel.api.display;

public final class TestHighPriorityDisplayProvider implements NotebookDisplayProvider {
    @Override public String id() { return "test-high-priority"; }
    @Override public int priority() { return 100; }
    @Override public boolean supports(Object value) { return value instanceof String; }
    @Override public NotebookDisplay render(Object value) {
        return new NotebookDisplay(java.util.Map.of(
                "text/plain", value.toString(),
                "text/html", "<strong>" + value + "</strong>"));
    }
}
