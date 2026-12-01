# JavaLand notebook examples

These notebooks are runnable starting points for the `javaland` Jupyter kernelspec.

## Notebooks

1. **[Getting started](01-getting-started.ipynb)** — persistent JShell state, Java declarations, records, and standard JDK APIs.
2. **[Notebook magics](02-notebook-magics.ipynb)** — discover available magics, inspect the working directory, and time an expression.
3. **[Rich display](03-rich-display.ipynb)** — display structured Java values and a chart using the compatibility kernel's built-in notebook helpers.

## Run

Build and install the compatibility kernel using the instructions in [kernel/jupyter/README.md](../kernel/jupyter/README.md), then start Jupyter from the repository root:

```bash
jupyter lab examples/
```

Open any notebook and select the **JavaLand** kernel.

## Compatibility notes

- These examples target the default `javaland` compatibility kernelspec.
- The rich-display example uses helper methods preloaded by that compatibility kernel. It is not a promise that those helpers are available in the experimental `javaland-native` kernelspec.
- The notebooks are learning examples, not security sandboxes. Java code executes with the permissions of the kernel process.
- The examples intentionally use small JDK and JavaLand APIs; they do not require Aljabr, AQLI, or Tafkir application code.
