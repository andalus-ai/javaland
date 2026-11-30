# JavaLand Kernel

The kernel layer adapts reusable Java execution to notebook protocols and user-facing notebook capabilities.

The current Jupyter implementation supports two launch paths during migration:

- Compatibility launcher: existing javaland kernelspec, using the transitional JJava BaseKernel adapter/transport.
- Native launcher: separate experimental javaland-native kernelspec, using JavaLand-owned protocol primitives, JeroMQ transport, coordinator, and message handler.

Both paths delegate Java evaluation to :runtime:execution. The native path is not yet the default.

See [Jupyter kernel](jupyter/README.md), [Architecture](../docs/architecture.md), [Installation](../docs/installation.md), and [Usage](../docs/usage-and-examples.md).
