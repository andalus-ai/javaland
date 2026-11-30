# JavaLand Agent Guidance

## Mission
JavaLand owns the reusable Java interactive development environment: Jupyter protocol integration, JShell execution, session lifecycle, dependency workflows, display, completion, and developer tooling.

## Boundaries
- Keep the generic kernel independent of Aljabr, AQLI, Tafkir, and any other ML framework.
- Framework-specific behavior belongs in optional integrations that consume published public APIs.
- Aljabr owns tensor/compute/ML primitives; AQLI owns inference and serving; Tafkir owns training and adaptation.
- Do not move domain logic into the kernel or duplicate framework APIs for notebook convenience.
- JBang is a first-class distribution and developer workflow, not a replacement for JShell's persistent interactive execution engine.

## Engineering principles
- Separate protocol transport, execution engine, session lifecycle, dependency resolution, display, completion, and integrations.
- Apply SOLID proportionally. Avoid abstractions without a demonstrated variation point.
- Maintain one source of truth for configuration and lifecycle ownership.
- Prefer modern JDK APIs, especially JShell APIs, over custom compilers or interpreters.
- Keep session state isolated between kernel processes; define cleanup for threads, sockets, classloaders, and native resources.
- Treat notebook execution as arbitrary code execution. Never claim sandboxing without actual process/container isolation.
- Preserve compatibility deliberately and document migration/deprecation behavior.

## Package and integration boundary
Use JavaLand-owned package names and public entry points. The generic kernel startup path must not preload any ML framework. Keep framework-specific displays, helpers, and domain behavior behind optional integrations.

## Extension contracts
- Keep optional integrations behind small public SPIs and Java ServiceLoader; the generic kernel must not require ML framework artifacts at runtime.
- Keep SPI contracts framework-neutral and transport-neutral in `kernel:api`; integrations should not depend on `kernel:jupyter` merely to implement a provider. Adapters translate extension results into Jupyter-specific objects.
- Discover extensions deterministically, validate provider identity, document classloader/process lifecycle, and test provider ordering and fallback behavior.
- Do not create a general plugin framework or custom command API until a real extension use case justifies its lifecycle and variation points.
- Keep the one-command installer user-local by default. Reuse existing compatible tools, verify downloaded build distributions, avoid replacing system JDKs, and document any package-manager elevation.

## Verification
- Add focused tests for protocol, execution, session lifecycle, completion, interruption, dependency handling, and MIME output.
- Test Jupyter startup and kernel handshake in a real local environment when possible.
- Verify JBang installation and launch from a clean user environment.
- Keep documentation aligned with tested capabilities; label roadmap items explicitly.
