package tech.kayys.javaland.kernel.jupyter;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/** A display operation emitted by Java code during one notebook cell. */
public record NotebookDisplayEvent(
        Type type, String displayId, Map<String, Object> data,
        Map<String, Object> metadata, boolean waitForClear) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Type { DISPLAY, UPDATE, CLEAR }

    public NotebookDisplayEvent {
        data = Map.copyOf(data);
        metadata = Map.copyOf(metadata);
    }
}
