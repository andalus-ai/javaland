package tech.kayys.javaland.kernel.jupyter;

import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import tech.kayys.javaland.kernel.api.display.NotebookDisplay;
import tech.kayys.javaland.kernel.api.display.NotebookDisplayRegistry;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Consumer;

/**
 * Adapts framework-neutral display extensions to the active Jupyter transport.
 * Built-in rendering remains the fallback when no extension claims a value.
 */
public final class NotebookDisplaySupport {
    private static final NotebookDisplayRegistry REGISTRY = NotebookDisplayRegistry.loadDefault();

    private NotebookDisplaySupport() {
    }

    /** Adds configured extension JARs/directories to the persistent JShell classpath. */
    public static void addExtensionClasspath(Consumer<String> classpathAdder) {
        Objects.requireNonNull(classpathAdder, "classpathAdder must not be null");
        REGISTRY.extensionPaths().forEach(path -> classpathAdder.accept(path.toString()));
    }

    public static DisplayData render(Object value, Function<Object, DisplayData> builtInRenderer) {
        Objects.requireNonNull(builtInRenderer, "builtInRenderer must not be null");
        NotebookDisplay extensionDisplay = REGISTRY.render(value);
        if (extensionDisplay == null) {
            return builtInRenderer.apply(value);
        }

        String plainText = extensionDisplay.data().getOrDefault("text/plain", String.valueOf(value));
        DisplayData result = new DisplayData(plainText);
        extensionDisplay.data().forEach((mimeType, payload) -> {
            if (!"text/plain".equals(mimeType)) {
                result.putData(mimeType, payload);
            }
        });
        return result;
    }
}
