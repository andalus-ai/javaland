package tech.kayys.javaland.kernel.api.display;

public final class TestLowPriorityDisplayProvider implements NotebookDisplayProvider {
    @Override public String id() { return "test-low-priority"; }
    @Override public int priority() { return 10; }
    @Override public boolean supports(Object value) { return value instanceof String; }
    @Override public NotebookDisplay render(Object value) {
        return NotebookDisplay.text(value.toString());
    }
}
