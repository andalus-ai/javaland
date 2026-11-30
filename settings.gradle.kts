rootProject.name = "javaland"

include(
    ":runtime:execution",
    ":kernel:api",
    ":protocol:jupyter",
    ":transport:jupyter-zmq",
    ":kernel:jupyter"
)

