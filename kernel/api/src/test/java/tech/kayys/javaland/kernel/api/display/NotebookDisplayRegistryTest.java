package tech.kayys.javaland.kernel.api.display;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NotebookDisplayRegistryTest {

    @Test
    void loadsProvidersFromServiceLoaderAndOrdersByPriority() {
        NotebookDisplayRegistry registry = NotebookDisplayRegistry.load(
                Thread.currentThread().getContextClassLoader());

        assertEquals(List.of("test-high-priority", "test-low-priority"),
                registry.providerIds().stream()
                        .filter(id -> id.startsWith("test-"))
                        .toList());
    }

    @Test
    void returnsNullWhenNoProviderClaimsValue() {
        NotebookDisplayRegistry registry = NotebookDisplayRegistry.load(
                new ClassLoader(null) {});

        assertNull(registry.render(new Object()));
    }
}
