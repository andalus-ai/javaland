# Releasing and publishing

JavaLand releases are created from version tags. A release tag is the source of truth for the Maven artifact version.

## Create a release

1. Ensure the complete CI suite passes on the commit intended for release.
2. Create and push an annotated semantic-version tag:

   ```bash
   git tag -a v0.1.0 -m "JavaLand 0.1.0"
   git push origin v0.1.0
   ```

3. The **JavaLand Release** workflow validates the tag, runs all Gradle tests, builds the compatibility and native standalone kernel JARs, publishes Java modules to GitHub Packages, and creates a GitHub Release with both kernel JARs attached.

The workflow only runs for tags beginning with `v`. It removes that prefix to derive the Gradle `javalandVersion`, so `v0.1.0` publishes Maven version `0.1.0`.

## Published Maven packages

Packages are published to the GitHub Maven registry for this repository:

`https://maven.pkg.github.com/andalus-ai/javaland`

| Module | Maven coordinates |
| --- | --- |
| Execution runtime | `tech.kayys.javaland:javaland-execution` |
| Kernel extension API | `tech.kayys.javaland:kernel-api` |
| Jupyter protocol | `tech.kayys.javaland.protocol:jupyter-protocol` |
| Jupyter ZeroMQ transport | `tech.kayys.javaland:javaland-jupyter-zmq` |
| Jupyter kernel adapter | `tech.kayys.javaland:kernel-jupyter` |

For example, a Gradle consumer can declare:

```kotlin
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/andalus-ai/javaland")
        credentials {
            username = providers.gradleProperty("gpr.user").orNull
                ?: System.getenv("GITHUB_ACTOR")
            password = providers.gradleProperty("gpr.key").orNull
                ?: System.getenv("GITHUB_TOKEN")
        }
    }
}

dependencies {
    implementation("tech.kayys.javaland:javaland-execution:0.1.0")
    implementation("tech.kayys.javaland:kernel-api:0.1.0")
}
```

GitHub Packages requires authentication to download packages. Consumers should use a personal access token with `read:packages` (and repository access where the repository is private). Never commit credentials.

## Workflow permissions and safety

The release workflow uses the repository-provided `GITHUB_TOKEN` with `contents: write` and `packages: write`. No long-lived publishing secret is required for publishing packages in this repository. The tag-triggered workflow does not run for ordinary pull requests or branch pushes.

Publishing is gated behind the full test suite. A failing test prevents package publication and GitHub Release creation. Do not bypass this gate to publish an unverified release.

## Artifacts

Each GitHub Release includes:

- `javaland-kernel.jar` — compatibility Jupyter kernel.
- `javaland-kernel-native.jar` — experimental JavaLand-native Jupyter kernel.

The Maven packages are thin reusable Java modules; the standalone JARs are distributed as GitHub Release assets.
