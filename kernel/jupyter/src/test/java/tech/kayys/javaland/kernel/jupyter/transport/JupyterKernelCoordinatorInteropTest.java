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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
                assertTrue(wireReply.identities().isEmpty(),
                        "DEALER consumes the ROUTER routing envelope before exposing the Jupyter payload");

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
    void controlRequestsRemainResponsiveWhileShellHandlerIsBlocked() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();
        CountDownLatch shellStarted = new CountDownLatch(1);
        CountDownLatch releaseShell = new CountDownLatch(1);

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket shell = clients.createSocket(SocketType.DEALER);
            shell.setLinger(0);
            shell.setReceiveTimeOut(3_000);
            assertTrue(shell.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.SHELL)));

            ZMQ.Socket control = clients.createSocket(SocketType.DEALER);
            control.setLinger(0);
            control.setReceiveTimeOut(3_000);
            assertTrue(control.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL)));

            JupyterMessageHandler handler = inbound -> {
                JupyterMessage request = inbound.message();
                if (inbound.channel()
                        == tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.SHELL) {
                    shellStarted.countDown();
                    try {
                        if (!releaseShell.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("test did not release blocked Shell handler");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Shell handler was interrupted", interrupted);
                    }
                    JupyterMessage reply = new JupyterMessage(
                            new JupyterMessageHeader("execute-reply", "javaland",
                                    request.header().session(), Instant.now().toString(),
                                    "execute_reply", "5.3"),
                            Map.of("msg_id", request.header().messageId()),
                            Map.of(), Map.of("status", "ok"));
                    return List.of(new JupyterOutboundMessage(inbound.channel(),
                            inbound.identities(), reply));
                }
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
            }, "jupyter-control-during-shell-interop-test");
            eventLoop.start();

            try {
                JupyterMessage execute = new JupyterMessage(
                        new JupyterMessageHeader("execute-1", "test", "session-shell",
                                Instant.now().toString(), "execute_request", "5.3"),
                        Map.of(), Map.of(), Map.of("code", "slow operation"));
                sendFrames(shell, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(execute, config))));
                assertTrue(shellStarted.await(3, TimeUnit.SECONDS),
                        "Shell handler did not start");

                JupyterMessage interrupt = new JupyterMessage(
                        new JupyterMessageHeader("interrupt-while-shell-1", "test",
                                "session-control", Instant.now().toString(),
                                "interrupt_request", "5.3"),
                        Map.of(), Map.of(), Map.of());
                sendFrames(control, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(interrupt, config))));

                JupyterWireMessage controlWire = multipartCodec.decode(receiveFrames(control));
                JupyterMessage controlReply = messageCodec.decode(controlWire.message(), config);
                assertEquals("interrupt_reply", controlReply.header().messageType());
                assertEquals("interrupt-while-shell-1", controlReply.parentHeader().get("msg_id"));
                assertEquals("ok", controlReply.content().get("status"));
                assertEquals(1L, releaseShell.getCount(),
                        "Control reply must arrive before the blocked Shell handler is released");

                releaseShell.countDown();
                JupyterWireMessage shellWire = multipartCodec.decode(receiveFrames(shell));
                JupyterMessage shellReply = messageCodec.decode(shellWire.message(), config);
                assertEquals("execute_reply", shellReply.header().messageType());
                assertEquals("execute-1", shellReply.parentHeader().get("msg_id"));
                assertNull(coordinatorFailure.get(),
                        "Coordinator failed while Shell and Control requests overlapped");
            } finally {
                releaseShell.countDown();
                coordinator.stop();
                eventLoop.join(2_000);
                coordinator.close();
                shell.close();
                control.close();
            }
            assertFalse(eventLoop.isAlive(), "Coordinator event loop did not stop");
            assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");
        }
    }



    @Test
    void controlInterruptStopsAnExecutingKernelCell() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext();
             JavaLandKernelMessageHandler handler =
                     new JavaLandKernelMessageHandler(new tech.kayys.javaland.kernel.jupyter.JavaLandKernel())) {
            ZMQ.Socket shell = clients.createSocket(SocketType.DEALER);
            shell.setLinger(0);
            shell.setReceiveTimeOut(5_000);
            assertTrue(shell.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.SHELL)));

            ZMQ.Socket control = clients.createSocket(SocketType.DEALER);
            control.setLinger(0);
            control.setReceiveTimeOut(5_000);
            assertTrue(control.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL)));

            JupyterKernelCoordinator coordinator =
                    new JupyterKernelCoordinator(transport, config, messageCodec, handler, false);
            AtomicReference<Throwable> coordinatorFailure = new AtomicReference<>();
            Thread eventLoop = new Thread(() -> {
                try {
                    coordinator.run();
                } catch (Throwable failure) {
                    coordinatorFailure.set(failure);
                }
            }, "jupyter-real-kernel-interrupt-interop-test");
            eventLoop.start();

            try {
                JupyterMessage execute = new JupyterMessage(
                        new JupyterMessageHeader("interruptible-execute", "test",
                                "session-interrupt", Instant.now().toString(),
                                "execute_request", "5.3"),
                        Map.of(), Map.of(), Map.of(
                                "code", "while (true) { Thread.sleep(10); }",
                                "silent", false, "store_history", true));
                sendFrames(shell, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(execute, config))));

                // Let JShell enter the long-running snippet before requesting interruption.
                Thread.sleep(500);
                JupyterMessage interrupt = new JupyterMessage(
                        new JupyterMessageHeader("interrupt-cell", "test",
                                "session-interrupt-control", Instant.now().toString(),
                                "interrupt_request", "5.3"),
                        Map.of(), Map.of(), Map.of());
                sendFrames(control, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(interrupt, config))));

                JupyterWireMessage controlWire = multipartCodec.decode(receiveFrames(control));
                JupyterMessage controlReply = messageCodec.decode(controlWire.message(), config);
                assertEquals("interrupt_reply", controlReply.header().messageType());
                assertEquals("interrupt-cell", controlReply.parentHeader().get("msg_id"));

                JupyterMessage executeReply = null;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (executeReply == null && System.nanoTime() < deadline) {
                    JupyterWireMessage shellWire = multipartCodec.decode(receiveFrames(shell));
                    JupyterMessage shellMessage = messageCodec.decode(shellWire.message(), config);
                    if ("execute_reply".equals(shellMessage.header().messageType())) {
                        executeReply = shellMessage;
                    }
                }
                assertNotNull(executeReply, "Interrupted cell must eventually produce execute_reply");
                assertEquals("error", executeReply.content().get("status"),
                        "JShell interruption should terminate the running cell as an execution error");
                assertEquals("interruptible-execute", executeReply.parentHeader().get("msg_id"));
                assertNull(coordinatorFailure.get(), "Coordinator failed while interrupting execution");
            } finally {
                coordinator.stop();
                eventLoop.join(2_000);
                coordinator.close();
                shell.close();
                control.close();
            }
            assertFalse(eventLoop.isAlive(), "Coordinator event loop did not stop");
            assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");
        }
    }


    @Test
    void realKernelShutdownRepliesBeforeCoordinatorAndHandlerClose() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterMessageCodec messageCodec = new JupyterMessageCodec();
        JupyterMultipartCodec multipartCodec = new JupyterMultipartCodec();
        byte[] frontendIdentity = "javaland-shutdown-frontend".getBytes(
                java.nio.charset.StandardCharsets.UTF_8);

        try (JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
             ZContext clients = new ZContext()) {
            ZMQ.Socket control = clients.createSocket(SocketType.DEALER);
            control.setIdentity(frontendIdentity);
            control.setLinger(0);
            control.setReceiveTimeOut(5_000);
            assertTrue(control.connect(transport.endpoints(config).get(
                    tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL)));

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
            }, "jupyter-real-kernel-shutdown-interop-test");
            eventLoop.start();

            JupyterMessage shutdown = new JupyterMessage(
                    new JupyterMessageHeader("shutdown-real-1", "test", "session-shutdown",
                            Instant.now().toString(), "shutdown_request", "5.3"),
                    Map.of(), Map.of(), Map.of("restart", true));
            try {
                sendFrames(control, multipartCodec.encode(new JupyterWireMessage(
                        List.of(), messageCodec.encode(shutdown, config))));

                JupyterWireMessage replyWire = multipartCodec.decode(receiveFrames(control));
                JupyterMessage reply = messageCodec.decode(replyWire.message(), config);
                assertEquals("shutdown_reply", reply.header().messageType());
                assertEquals("shutdown-real-1", reply.parentHeader().get("msg_id"));
                assertEquals(true, reply.content().get("restart"));
                assertTrue(replyWire.identities().isEmpty(),
                        "DEALER consumes the ROUTER routing envelope; reply correlation is verified by parent_header");

                eventLoop.join(3_000);
                assertFalse(eventLoop.isAlive(), "Coordinator did not exit after shutdown_reply");
                assertFalse(coordinator.isRunning(), "Coordinator must stop after shutdown");
                assertNull(coordinatorFailure.get(), "Coordinator failed during shutdown");

                JupyterInboundMessage afterClose = new JupyterInboundMessage(
                        tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel.CONTROL,
                        List.of(frontendIdentity), shutdown);
                assertTrue(handler.handle(afterClose).isEmpty(),
                        "The coordinator must close the actual kernel handler");
            } finally {
                coordinator.close();
                control.close();
            }
        }
    }


    @Test
    void handlerCloseFailureDoesNotPreventOwnedTransportShutdown() throws Exception {
        JupyterConnectionConfig config = connectionConfig();
        JupyterZmqTransport transport = JupyterZmqTransport.bind(config);
        class FailingCloseHandler implements JupyterMessageHandler, AutoCloseable {
            @Override
            public List<JupyterOutboundMessage> handle(JupyterInboundMessage inbound) {
                return List.of();
            }

            @Override
            public void close() {
                throw new IllegalStateException("simulated handler cleanup failure");
            }
        }
        JupyterKernelCoordinator coordinator = new JupyterKernelCoordinator(
                transport, config, new JupyterMessageCodec(), new FailingCloseHandler(), true);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class, coordinator::close);
        assertTrue(failure.getMessage().contains("Unable to close Jupyter message handler"));
        assertThrows(IllegalStateException.class, () -> transport.poll(0),
                "owned transport must close even when handler cleanup fails");
        assertDoesNotThrow(coordinator::close,
                "coordinator close must remain idempotent after a cleanup failure");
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
