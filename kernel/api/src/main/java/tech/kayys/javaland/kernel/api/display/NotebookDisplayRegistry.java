package tech.kayys.javaland.kernel.api.display;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;

/** Discovers and orders display providers available to one kernel process. */
public final class NotebookDisplayRegistry {
    public static final String EXTENSIONS_ENV = "JAVALAND_EXTENSIONS";

    private final List<NotebookDisplayProvider> providers;
    private final List<Path> extensionPaths;

    private NotebookDisplayRegistry(List<NotebookDisplayProvider> providers, List<Path> extensionPaths) {
        this.providers = List.copyOf(providers);
        this.extensionPaths = List.copyOf(extensionPaths);
    }

    public static NotebookDisplayRegistry loadDefault() {
        ClassLoader parent = Thread.currentThread().getContextClassLoader();
        if (parent == null) {
            parent = NotebookDisplayProvider.class.getClassLoader();
        }

        String configured = System.getenv(EXTENSIONS_ENV);
        if (configured == null || configured.isBlank()) {
            return load(parent, List.of());
        }

        List<URL> urls = new ArrayList<>();
        List<Path> paths = new ArrayList<>();
        for (String entry : configured.split(java.util.regex.Pattern.quote(
                java.io.File.pathSeparator))) {
            if (entry.isBlank()) {
                continue;
            }
            Path path = Path.of(entry).toAbsolutePath().normalize();
            if (!Files.exists(path)) {
                throw new IllegalStateException("JavaLand extension path does not exist: " + path);
            }
            if (paths.contains(path)) {
                continue;
            }
            paths.add(path);
            try {
                urls.add(path.toUri().toURL());
            } catch (IOException exception) {
                throw new IllegalStateException("Unable to load JavaLand extension path: " + path, exception);
            }
        }

        URLClassLoader extensionLoader = new URLClassLoader(urls.toArray(URL[]::new), parent);
        Thread.currentThread().setContextClassLoader(extensionLoader);
        return load(extensionLoader, paths);
    }

    public static NotebookDisplayRegistry load(ClassLoader classLoader) {
        return load(classLoader, List.of());
    }

    private static NotebookDisplayRegistry load(ClassLoader classLoader, List<Path> extensionPaths) {
        Objects.requireNonNull(classLoader, "classLoader must not be null");
        List<NotebookDisplayProvider> discovered = new ArrayList<>(ServiceLoader
                .load(NotebookDisplayProvider.class, classLoader)
                .stream()
                .map(ServiceLoader.Provider::get)
                .toList());

        Set<String> ids = new HashSet<>();
        for (NotebookDisplayProvider provider : discovered) {
            if (provider.id() == null || provider.id().isBlank()) {
                throw new IllegalStateException("Notebook display provider id must not be blank");
            }
            if (!ids.add(provider.id())) {
                throw new IllegalStateException("Duplicate notebook display provider id: " + provider.id());
            }
        }
        discovered.sort(Comparator.comparingInt(NotebookDisplayProvider::priority).reversed()
                .thenComparing(NotebookDisplayProvider::id));
        return new NotebookDisplayRegistry(discovered, extensionPaths);
    }

    /** Returns the first matching provider result, or {@code null} when none match. */
    public NotebookDisplay render(Object value) {
        if (value == null) {
            return null;
        }
        for (NotebookDisplayProvider provider : providers) {
            if (provider.supports(value)) {
                return Objects.requireNonNull(provider.render(value),
                        () -> "Notebook display provider returned null: " + provider.id());
            }
        }
        return null;
    }

    public List<String> providerIds() {
        return providers.stream().map(NotebookDisplayProvider::id).toList();
    }

    /** Paths made available to the notebook JShell session at startup. */
    public List<Path> extensionPaths() {
        return extensionPaths;
    }
}
