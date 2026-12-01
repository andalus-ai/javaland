# JavaLand Extensions

JavaLand's generic kernel must remain independent of application and ML frameworks. Optional capabilities are added through small Java service-provider interfaces (SPIs), not by adding framework-specific branches to the kernel.

## Notebook display provider SPI

The public contracts live in the dependency-light `kernel:api` module. Extension projects can depend on `tech.kayys.javaland:kernel-api` (or the matching Gradle project) without depending on Jupyter or JeroMQ.

The first public extension point is:

- `tech.kayys.javaland.kernel.api.display.NotebookDisplayProvider`
- `tech.kayys.javaland.kernel.api.display.NotebookDisplay`

A provider claims values it understands and returns a MIME bundle. The SPI has no dependency on Aljabr, AQLI, Tafkir, or Jupyter's transport classes.

~~~java
package example;

import java.util.Map;
import tech.kayys.javaland.kernel.api.display.NotebookDisplay;
import tech.kayys.javaland.kernel.api.display.NotebookDisplayProvider;

public final class ExampleDisplayProvider implements NotebookDisplayProvider {
    @Override
    public String id() {
        return "example.display";
    }

    @Override
    public int priority() {
        return 50;
    }

    @Override
    public boolean supports(Object value) {
        return value != null && value.getClass().getName().equals("example.ExampleValue");
    }

    @Override
    public NotebookDisplay render(Object value) {
        try {
            String label = String.valueOf(value.getClass().getMethod("label").invoke(value));
            return new NotebookDisplay(Map.of(
                "text/plain", value.toString(),
                "text/html", "<strong>" + escape(label) + "</strong>"
            ));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Unable to render ExampleValue", failure);
        }
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }
}
~~~

Register the implementation in the provider JAR at:

```
META-INF/services/tech.kayys.javaland.kernel.api.display.NotebookDisplayProvider
```

The file contains one implementation class name per line:

```
example.ExampleDisplayProvider
```

## Load extension JARs

Set `JAVALAND_EXTENSIONS` to one or more JAR files or class directories. Separate multiple entries with the platform path separator (`:` on macOS/Linux).

~~~bash
export JAVALAND_EXTENSIONS="$HOME/.javaland/extensions/example-display.jar"
jupyter lab
~~~

The kernel discovers providers once during process startup using Java's `ServiceLoader`. Configured JARs and directories are also added to the persistent JShell classpath, so notebook cells can use the extension's public types. Provider order is deterministic: higher `priority()` first, then provider ID. Provider IDs must be unique within the process.

Providers should:
- return a stable, nonblank ID;
- keep `supports` fast and side-effect free;
- return a non-empty MIME bundle;
- include `text/plain` when a useful plain-text fallback exists;
- escape or sanitize untrusted content before returning `text/html`;
- avoid depending on Jupyter transport, kernel lifecycle, or other optional frameworks.

A provider exception is treated as an evaluation failure rather than silently hiding an extension bug. If no provider claims a value, JavaLand's built-in renderer and then ordinary Java `toString()` fallback are used.

## Lifecycle and security

Extensions execute inside the kernel process with the same operating-system permissions as notebook code. They are trusted code, not sandboxed plugins. The extension class loader lives for the lifetime of the kernel process; restart the kernel after changing extension JARs.

The display provider SPI is the first extension contract, not a general-purpose plugin framework. Future extension points (for example, custom notebook commands) should be introduced only when a stable variation point and lifecycle owner are clear.
