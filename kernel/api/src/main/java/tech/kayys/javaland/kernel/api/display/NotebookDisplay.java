package tech.kayys.javaland.kernel.api.display;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A framework-neutral MIME bundle produced by a notebook display extension.
 *
 * <p>Keys are MIME types such as {@code text/plain}, {@code text/html}, or
 * {@code image/png}. Values are the corresponding textual or encoded payloads.
 * Binary payloads should be Base64-encoded for this initial SPI.</p>
 */
public record NotebookDisplay(Map<String, String> data) {
    public NotebookDisplay {
        Objects.requireNonNull(data, "data must not be null");
        if (data.isEmpty()) {
            throw new IllegalArgumentException("display data must contain at least one MIME representation");
        }
        Map<String, String> copy = new LinkedHashMap<>();
        data.forEach((mimeType, value) -> {
            if (mimeType == null || mimeType.isBlank()) {
                throw new IllegalArgumentException("MIME type must not be blank");
            }
            copy.put(mimeType, Objects.requireNonNull(value, "MIME value must not be null"));
        });
        data = Map.copyOf(copy);
    }

    public static NotebookDisplay text(String value) {
        return new NotebookDisplay(Map.of("text/plain", Objects.requireNonNull(value, "value")));
    }
}
