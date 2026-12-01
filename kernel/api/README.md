# JavaLand Kernel API

Framework-neutral public contracts for optional JavaLand kernel integrations.

The first API is the notebook display provider SPI:

- `tech.kayys.javaland.kernel.api.display.NotebookDisplay`
- `tech.kayys.javaland.kernel.api.display.NotebookDisplayProvider`

This module has no dependency on Jupyter, JeroMQ, Aljabr, AQLI, Tafkir, or the kernel implementation. Extension projects should depend on this module rather than `kernel:jupyter`.

See [extension development](../../docs/extensions.md) for ServiceLoader registration and runtime loading.
