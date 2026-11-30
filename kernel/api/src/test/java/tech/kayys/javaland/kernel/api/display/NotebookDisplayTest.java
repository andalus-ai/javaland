package tech.kayys.javaland.kernel.api.display;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NotebookDisplayTest {

    @Test
    void copiesMimeDataIntoAnImmutableMap() {
        Map<String, String> source = new HashMap<>();
        source.put("text/plain", "hello");

        NotebookDisplay display = new NotebookDisplay(source);
        source.put("text/html", "<b>hello</b>");

        assertEquals(Map.of("text/plain", "hello"), display.data());
        assertThrows(UnsupportedOperationException.class,
                () -> display.data().put("text/html", "<b>hello</b>"));
    }

    @Test
    void rejectsAnEmptyMimeBundle() {
        assertThrows(IllegalArgumentException.class, () -> new NotebookDisplay(Map.of()));
    }
}
