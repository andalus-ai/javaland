rootProject.name = "javaland"

include(
    ":runtime:execution",
    ":kernel:api",
    ":protocol:jupyter",
    ":transport:jupyter-zmq",
    ":kernel:jupyter"
)

// Keep Gradle module coordinates unique: protocol:jupyter and kernel:jupyter
// otherwise share the same group/name/version and can be substituted cyclically.
project(":protocol:jupyter").name = "jupyter-protocol"

