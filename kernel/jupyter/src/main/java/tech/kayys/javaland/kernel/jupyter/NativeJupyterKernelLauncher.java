package tech.kayys.javaland.kernel.jupyter;

import tech.kayys.javaland.kernel.jupyter.transport.JavaLandKernelMessageHandler;
import tech.kayys.javaland.kernel.jupyter.transport.JupyterKernelCoordinator;
import tech.kayys.javaland.kernel.jupyter.transport.JupyterDiagnostics;
import tech.kayys.javaland.protocol.jupyter.JupyterConnectionConfig;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqTransport;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Experimental JavaLand-owned Jupyter launcher.
 *
 * <p>The default kernelspec continues to use {@link KernelLauncher} until the
 * native protocol path has parity with the transitional adapter and passes
 * end-to-end Jupyter client tests.</p>
 */
public final class NativeJupyterKernelLauncher {

    private NativeJupyterKernelLauncher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("Usage: NativeJupyterKernelLauncher <connection-file>");
            throw new IllegalArgumentException("Exactly one Jupyter connection file is required");
        }

        Path connectionFile = Path.of(args[0]).toAbsolutePath().normalize();
        String json = Files.readString(connectionFile);
        JupyterConnectionConfig config = JupyterConnectionConfig.fromJson(json);

        JupyterDiagnostics.log("starting native launcher with connection config: %s", config);
        JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
        JupyterDiagnostics.log("ZeroMQ sockets bound: %s", transport.endpoints(config));
        JavaLandKernelMessageHandler handler = new JavaLandKernelMessageHandler();
        JupyterKernelCoordinator coordinator =
                new JupyterKernelCoordinator(transport, config,
                        new tech.kayys.javaland.protocol.jupyter.JupyterMessageCodec(),
                        handler, true);

        Thread shutdownHook = new Thread(coordinator::close, "javaland-jupyter-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        try {
            coordinator.run();
        } finally {
            coordinator.close();
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException shutdownInProgress) {
                // The JVM is already running shutdown hooks; the hook owns cleanup.
            }
        }
    }
}
