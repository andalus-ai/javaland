package tech.kayys.javaland.kernel.jupyter.transport;

import org.junit.jupiter.api.Test;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;
import tech.kayys.javaland.protocol.jupyter.JupyterConnectionConfig;
import tech.kayys.javaland.protocol.jupyter.JupyterMessage;
import tech.kayys.javaland.protocol.jupyter.JupyterMessageCodec;
import tech.kayys.javaland.protocol.jupyter.JupyterMessageHeader;
import tech.kayys.javaland.protocol.jupyter.SerializedJupyterMessage;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterMultipartCodec;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterWireMessage;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqTransport;

import java.net.ServerSocket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the protocol coordinator over real JeroMQ sockets, not mocked channels. */
class JupyterKernelCoordinatorInteropTest {

    @Test
    void dealerKernelInfoRequestReceivesSignedCorrelatedReply() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket dealer = clients.createSocket(SocketType.DEALER);
            dealer.setLinger(0);
            dealer.setReceiveTimeOut(3_000);
            assertTrue(dealer.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.SHELL)));

            JupyterMessageHandler handler = inbound -> {
                JupyterMessage request = inbound.message();
                JupyterMessage reply = new JupyterMessage(
                        new JupyterMessageHeader("reply-1", "javaland", request.header().session(),
                                Instant.now().toString(), "kernel_info_reply", "5.3"),
                        Map.of("msg_id", request.header().messageId()),
                        Map.of(),
                        Map.of("status", "ok", "implementation", "javaland",
                                "implementation_version", "0.1.0"));
                return List.of(new JupyterOutboundMessage(inbound.channel(),
                        inbound.identities(), reply));
            };

            JupyterKernelCoordinator coordinator =
                    new JupyterKernelCoordinator(transport, config, handler);
            AtomicReference<Throwable> coordinatorFailure = new AtomicReference<>();
            Thread eventLoop = new Thread(() -> {
                try {
                    coordinator.run();
                } catch (Throwable failure) {
                    coordinatorFailure.set(failure);
                }
            }, "jupyter-coordinator-interop-test");
            eventLoop.start();

            try {
                JupyterMessage request = new JupyterMessage(
                        new JupyterMessageHeader("request-1", "test", "session-1",
                                Instant.now().toString(), "kernel_info_request", "5.3"),
                        Map.of(), Map.of(), Map.of());
                SerializedJupyterMessage serialized = messageCodec.encode(request, config);
                sendFrames(dealer, multipartCodec.encode(new JupyterWireMessage(List.of(), serialized)));

                List<byte[]> receivedFrames = receiveFrames(dealer);
                JupyterWireMessage received = multipartCodec.decode(receivedFrames);
                JupyterMessage response = messageCodec.decode(received.message(), config);

                assertEquals("kernel_info_reply", response.header().messageType());
                assertEquals("request-1", response.parentHeader().get("msg_id"));
                assertEquals("javaland", response.content().get("implementation"));
                assertTrue(received.identities().isEmpty());
                assertNull(coordinatorFailure.get(), "Coordinator failed during request dispatch");
            } finally {
                coordinator.stop();
                eventLoop.join(2_000);
                coordinator.close();
                dealer.close();
            }
            assertFalse(eventLoop.isAlive(), "Coordinator event loop did not stop");
            assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");
        }
    }


    @Test
    void controlInterruptAndHeartbeatAreServicedByCoordinator() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket control = clients.createSocket(SocketType.DEALER);
            control.setLinger(0);
            control.setReceiveTimeOut(3_000);
            assertTrue(control.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL)));

            ZMQ.Socket heartbeat = clients.createSocket(SocketType.REQ);
            heartbeat.setLinger(0);
            heartbeat.setReceiveTimeOut(3_000);
            assertTrue(heartbeat.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.HEARTBEAT)));

            JupyterMessageHandler handler = inbound -> {
                assertEquals(tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL,
                        inbound.channel());
                JupyterMessage request = inbound.message();
                JupyterMessage reply = new JupyterMessage(
                        new JupyterMessageHeader("interrupt-reply", "javaland",
                                request.header().session(), Instant.now().toString(),
                                "interrupt_reply", "5.3"),
                        Map.of("msg_id", request.header().messageId()),
                        Map.of(), Map.of("status", "ok"));
                return List.of(new JupyterOutboundMessage(inbound.channel(),
                        inbound.identities(), reply));
            };

            JupyterKernelCoordinator coordinator =
                    new JupyterKernelCoordinator(transport, config, handler);
            AtomicReference<Throwable> coordinatorFailure = new AtomicReference<>();
            Thread eventLoop = new Thread(() -> {
                try {
                    coordinator.run();
                } catch (Throwable failure) {
                    coordinatorFailure.set(failure);
                }
            }, "jupyter-control-heartbeat-interop-test");
            eventLoop.start();

            try {
                JupyterMessage interrupt = new JupyterMessage(
                        new JupyterMessageHeader("interrupt-1", "test", "session-control",
                                Instant.now().toString(), "interrupt_request", "5.3"),
                        Map.of(), Map.of(), Map.of());
                sendFrames(control, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(interrupt, config))));

                JupyterWireMessage wireReply = multipartCodec.decode(receiveFrames(control));
                JupyterMessage interruptReply = messageCodec.decode(wireReply.message(), config);
                assertEquals("interrupt_reply", interruptReply.header().messageType());
                assertEquals("interrupt-1", interruptReply.parentHeader().get("msg_id"));
                assertEquals("ok", interruptReply.content().get("status"));
                assertEquals(1, wireReply.identities().size());

                byte[] heartbeatPayload = "javaland-heartbeat".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(heartbeat.send(heartbeatPayload, 0));
                assertArrayEquals(heartbeatPayload, heartbeat.recv(0),
                        "Heartbeat channel must echo the exact raw frame");

                assertNull(coordinatorFailure.get(), "Coordinator failed while servicing control/heartbeat");
            } finally {
                coordinator.stop();
                eventLoop.join(2_000);
                coordinator.close();
                control.close();
                heartbeat.close();
            }
            assertFalse(eventLoop.isAlive(), "Coordinator event loop did not stop");
            assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");
        }
    }


    @Test
    void realKernelExecutesCellPublishesIopubAndCompletesStdinRoundTrip() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();
        byte[] frontendIdentity = "javaland-frontend".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket shell = clients.createSocket(SocketType.DEALER);
            shell.setIdentity(frontendIdentity);
            shell.setLinger(0);
            shell.setReceiveTimeOut(5_000);
            assertTrue(shell.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.SHELL)));

            ZMQ.Socket stdin = clients.createSocket(SocketType.DEALER);
            stdin.setIdentity(frontendIdentity);
            stdin.setLinger(0);
            stdin.setReceiveTimeOut(5_000);
            assertTrue(stdin.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.STDIN)));

            ZMQ.Socket iopub = clients.createSocket(SocketType.SUB);
            iopub.subscribe(new byte[0]);
            iopub.setLinger(0);
            iopub.setReceiveTimeOut(5_000);
            assertTrue(iopub.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.IOPUB)));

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
                Thread.sleep(200);
                JupyterMessage execute = new JupyterMessage(
                        new JupyterMessageHeader("execute-stdin-1", "test", "session-real-kernel",
                                Instant.now().toString(), "execute_request", "5.3"),
                        Map.of(), Map.of(),
                        Map.of("code", "System.out.println(\\"cell stdout\\"); "
                                        + "new java.util.Scanner(System.in).nextLine()",
                                "silent", false, "store_history", true, "allow_stdin", true));
                sendFrames(shell, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(execute, config))));

                JupyterWireMessage inputWire = multipartCodec.decode(receiveFrames(stdin));
                JupyterMessage inputRequest = messageCodec.decode(inputWire.message(), config);
                assertEquals("input_request", inputRequest.header().messageType());
                assertEquals("execute-stdin-1", inputRequest.parentHeader().get("msg_id"));
                assertEquals(1, inputWire.identities().size());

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
        assertNotNull(frame, "Timed out waiting for Jupyter reply");
        frames.add(frame);
        while (socket.hasReceiveMore()) {
            frame = socket.recv(0);
            assertNotNull(frame, "Multipart Jupyter reply ended unexpectedly");
            frames.add(frame);
        }
        return frames;
    }
}
