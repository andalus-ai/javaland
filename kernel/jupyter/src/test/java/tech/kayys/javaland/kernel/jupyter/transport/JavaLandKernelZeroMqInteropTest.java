package tech.kayys.javaland.kernel.jupyter.transport;

import org.junit.jupiter.api.Test;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;
import tech.kayys.javaland.protocol.jupyter.JupyterConnectionConfig;
import tech.kayys.javaland.protocol.jupyter.JupyterMessage;
import tech.kayys.javaland.protocol.jupyter.JupyterMessageCodec;
import tech.kayys.javaland.protocol.jupyter.JupyterMessageHeader;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterMultipartCodec;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterWireMessage;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqTransport;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the actual JShell-backed JavaLand kernel through the native ZeroMQ coordinator. */
class JavaLandKernelZeroMqInteropTest {

    @Test
    void executesCellPublishesIopubAndCompletesStdinRoundTrip() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();
        byte[] frontendIdentity = "javaland-frontend".getBytes(StandardCharsets.UTF_8);

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket shell = clients.createSocket(SocketType.DEALER);
            shell.setIdentity(frontendIdentity);
            shell.setLinger(0);
            shell.setReceiveTimeOut(5_000);
            assertTrue(shell.connect(transport.endpoints(config).get(JupyterZmqChannel.SHELL)));

            ZMQ.Socket stdin = clients.createSocket(SocketType.DEALER);
            stdin.setIdentity(frontendIdentity);
            stdin.setLinger(0);
            stdin.setReceiveTimeOut(5_000);
            assertTrue(stdin.connect(transport.endpoints(config).get(JupyterZmqChannel.STDIN)));

            ZMQ.Socket iopub = clients.createSocket(SocketType.SUB);
            iopub.subscribe(new byte[0]);
            iopub.setLinger(0);
            iopub.setReceiveTimeOut(5_000);
            assertTrue(iopub.connect(transport.endpoints(config).get(JupyterZmqChannel.IOPUB)));

            JavaLandKernelMessageHandler handler = new JavaLandKernelMessageHandler();
            JupyterKernelCoordinator coordinator =
                    new JupyterKernelCoordinator(transport, config, messageCodec, handler, false);
            AtomicReference<Throwable> coordinatorFailure = new AtomicReference<>();
            Thread eventLoop = new Thread(() -> {
                try {
                    coordinator.run();
                } catch (Throwable failure) {
                    coordinatorFailure.set(failure);
                }
            }, "jupyter-real-kernel-interop-test");
            eventLoop.start();

            try {
                // Allow the SUB subscription to propagate before the first PUB event.
                Thread.sleep(300);
                JupyterMessage execute = new JupyterMessage(
                        new JupyterMessageHeader("execute-stdin-1", "test", "session-real-kernel",
                                Instant.now().toString(), "execute_request", "5.3"),
                        Map.of(), Map.of(),
                        Map.of("code", "System.out.println(\"cell stdout\"); "
                                        + "new java.util.Scanner(System.in).nextLine()",
                                "silent", false, "store_history", true, "allow_stdin", true));
                sendFrames(shell, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(execute, config))));

                JupyterWireMessage inputWire = multipartCodec.decode(receiveFrames(stdin));
                JupyterMessage inputRequest = messageCodec.decode(inputWire.message(), config);
                assertEquals("input_request", inputRequest.header().messageType());
                assertEquals("execute-stdin-1", inputRequest.parentHeader().get("msg_id"));
                assertTrue(inputWire.identities().isEmpty(),
                        "DEALER consumes the ROUTER routing envelope; it is not part of the Jupyter payload");

                JupyterMessage inputReply = new JupyterMessage(
                        new JupyterMessageHeader("input-reply-1", "test", "session-real-kernel",
                                Instant.now().toString(), "input_reply", "5.3"),
                        Map.of("msg_id", "execute-stdin-1"), Map.of(),
                        Map.of("value", "frontend input"));
                sendFrames(stdin, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(inputReply, config))));

                List<String> iopubTypes = new ArrayList<>();
                boolean idle = false;
                while (!idle) {
                    JupyterWireMessage eventWire = multipartCodec.decode(receiveFrames(iopub));
                    JupyterMessage event = messageCodec.decode(eventWire.message(), config);
                    iopubTypes.add(event.header().messageType());
                    if ("stream".equals(event.header().messageType())) {
                        assertEquals("cell stdout", event.content().get("text").toString().strip());
                    }
                    if ("execute_result".equals(event.header().messageType())) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> data = (Map<String, Object>) event.content().get("data");
                        assertEquals("frontend input", data.get("text/plain"));
                    }
                    idle = "status".equals(event.header().messageType())
                            && "idle".equals(event.content().get("execution_state"));
                }

                JupyterWireMessage shellWire = multipartCodec.decode(receiveFrames(shell));
                JupyterMessage executeReply = messageCodec.decode(shellWire.message(), config);
                assertEquals("execute_reply", executeReply.header().messageType());
                assertEquals("execute-stdin-1", executeReply.parentHeader().get("msg_id"));
                assertEquals("ok", executeReply.content().get("status"));
                assertTrue(iopubTypes.containsAll(List.of(
                        "status", "execute_input", "stream", "execute_result")));
                assertNull(coordinatorFailure.get(), "Coordinator failed during real kernel execution");
            } finally {
                coordinator.stop();
                eventLoop.join(3_000);
                coordinator.close();
                shell.close();
                stdin.close();
                iopub.close();
            }
            assertFalse(eventLoop.isAlive(), "Coordinator event loop did not stop");
            assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");
        }
    }

    private static JupyterConnectionConfig connectionConfig() throws Exception {
        int[] ports = new int[5];
        List<ServerSocket> reservations = new ArrayList<>();
        try {
            for (int i = 0; i < ports.length; i++) {
                ServerSocket reservation = new ServerSocket(0);
                reservations.add(reservation);
                ports[i] = reservation.getLocalPort();
            }
        } finally {
            for (ServerSocket reservation : reservations) {
                reservation.close();
            }
        }
        return new JupyterConnectionConfig("tcp", "127.0.0.1",
                ports[0], ports[1], ports[2], ports[3], ports[4],
                "javaland-test-key", "hmac-sha256");
    }

    private static void sendFrames(ZMQ.Socket socket, List<byte[]> frames) {
        for (int i = 0; i < frames.size(); i++) {
            boolean sent = i == frames.size() - 1
                    ? socket.send(frames.get(i), 0)
                    : socket.sendMore(frames.get(i));
            assertTrue(sent, "Unable to send multipart frame " + i);
        }
    }

    private static List<byte[]> receiveFrames(ZMQ.Socket socket) {
        List<byte[]> frames = new ArrayList<>();
        byte[] frame = socket.recv(0);
        assertNotNull(frame, "Timed out waiting for Jupyter message");
        frames.add(frame);
        while (socket.hasReceiveMore()) {
            frame = socket.recv(0);
            assertNotNull(frame, "Multipart Jupyter message ended unexpectedly");
            frames.add(frame);
        }
        return frames;
    }
}
