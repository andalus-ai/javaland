package tech.kayys.javaland.kernel.jupyter;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

/**
 * Java-facing display API injected into a persistent notebook JShell session.
 *
 * <p>JShell's default execution engine runs snippets in a separate JVM. This bridge
 * therefore uses an authenticated loopback socket rather than relying on shared
 * static state between the kernel and the execution process.</p>
 */
public final class NotebookDisplayBridge implements AutoCloseable {
    private static final Map<String, NotebookDisplayBridge> SESSIONS = new ConcurrentHashMap<>();

    private final ConcurrentLinkedQueue<NotebookDisplayEvent> events = new ConcurrentLinkedQueue<>();
    private final String sessionId;
    private final String token;
    private final ServerSocket server;
    private final Thread acceptThread;
    private final java.util.Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final Socket clientSocket;
    private final ObjectOutputStream clientOutput;
    private volatile boolean closed;

    private NotebookDisplayBridge(String sessionId, String token, ServerSocket server) {
        this.sessionId = sessionId;
        this.token = token;
        this.server = server;
        this.clientSocket = null;
        this.clientOutput = null;
        this.acceptThread = new Thread(this::acceptClients, "javaland-display-bridge-" + sessionId);
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    private NotebookDisplayBridge(String sessionId, Socket socket, ObjectOutputStream output) {
        this.sessionId = sessionId;
        this.token = null;
        this.server = null;
        this.clientSocket = socket;
        this.clientOutput = output;
        this.acceptThread = null;
    }

    /** Resolves the host-side bridge instance for integrations running in the kernel JVM. */
    public static NotebookDisplayBridge attach(String sessionId) {
        NotebookDisplayBridge bridge = SESSIONS.get(Objects.requireNonNull(sessionId, "sessionId"));
        if (bridge == null || bridge.clientSocket != null) {
            throw new IllegalStateException("Notebook display session is no longer active");
        }
        return bridge;
    }

    /**
     * Connects a JShell execution process to the kernel-owned display event channel.
     * The connection is restricted to loopback and authenticated with a per-session token.
     */
    public static NotebookDisplayBridge attach(String sessionId, String host, int port, String token) {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        Objects.requireNonNull(host, "host must not be null");
        Objects.requireNonNull(token, "token must not be null");
        try {
            Socket socket = new Socket();
            socket.connect(new java.net.InetSocketAddress(host, port), 5_000);
            socket.setTcpNoDelay(true);
            DataOutputStream handshake = new DataOutputStream(socket.getOutputStream());
            handshake.writeUTF(token);
            handshake.flush();
            ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            return new NotebookDisplayBridge(sessionId, socket, output);
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to connect to the JavaLand notebook display bridge", failure);
        }
    }

    static NotebookDisplayBridge create() {
        String id = UUID.randomUUID().toString();
        String token = UUID.randomUUID().toString();
        try {
            ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
            NotebookDisplayBridge bridge = new NotebookDisplayBridge(id, token, server);
            SESSIONS.put(id, bridge);
            return bridge;
        } catch (IOException failure) {
            throw new UncheckedIOException("Unable to start the JavaLand notebook display bridge", failure);
        }
    }

    /** Java source expression that attaches a snippet to this session's event channel. */
    String attachExpression() {
        if (server == null || closed) {
            throw new IllegalStateException("Only an active kernel-side bridge can create an attach expression");
        }
        return "tech.kayys.javaland.kernel.jupyter.NotebookDisplayBridge.attach("
                + quote(sessionId) + ", " + quote(InetAddress.getLoopbackAddress().getHostAddress())
                + ", " + server.getLocalPort() + ", " + quote(token) + ")";
    }

    /** Publishes a MIME bundle and returns its display identifier. */
    public String display(Map<String, ?> data) { return display(data, Map.of()); }

    /** Publishes a MIME bundle with metadata and returns its display identifier. */
    public String display(Map<String, ?> data, Map<String, ?> metadata) {
        String id = UUID.randomUUID().toString();
        publish(new NotebookDisplayEvent(NotebookDisplayEvent.Type.DISPLAY, id,
                immutableMap(data), immutableMap(metadata), false));
        return id;
    }

    /** Publishes a plain-text representation of a Java value. */
    public String display(Object value) { return display(Map.of("text/plain", String.valueOf(value))); }

    /**
     * Evaluates and renders a value inside the JShell execution process, before
     * JShell converts the expression result to a String.
     */
    public String displayValue(Supplier<?> valueSupplier) {
        Objects.requireNonNull(valueSupplier, "valueSupplier must not be null");
        Object value = valueSupplier.get();
        DisplayData rendered = NotebookDisplaySupport.render(
                value, candidate -> tech.kayys.javaland.jupyter.TensorDisplay.render(candidate, null));
        if (rendered == null) {
            return display(value);
        }

        Map<String, Object> bundle = new LinkedHashMap<>();
        Object plain = rendered.getData(MIMEType.TEXT_PLAIN);
        bundle.put("text/plain", plain == null ? String.valueOf(value) : plain);
        addMimeData(rendered, bundle, "text/html", MIMEType.TEXT_HTML);
        addMimeData(rendered, bundle, "image/png", MIMEType.IMAGE_PNG);
        addMimeData(rendered, bundle, "audio/wav", MIMEType.parse("audio/wav"));
        return display(bundle);
    }

    private static void addMimeData(
            DisplayData rendered, Map<String, Object> bundle, String mimeType, MIMEType type) {
        try {
            if (rendered.hasDataForType(type)) {
                Object payload = rendered.getData(type);
                if (payload != null) {
                    bundle.put(mimeType, payload);
                }
            }
        } catch (Exception ignored) {
            // A renderer may not support every optional MIME type.
        }
    }

    /** Updates a display previously created in this kernel session. */
    public void update(String id, Map<String, ?> data) { update(id, data, Map.of()); }

    /** Updates a display previously created in this kernel session. */
    public void update(String id, Map<String, ?> data, Map<String, ?> metadata) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("displayId must not be blank");
        publish(new NotebookDisplayEvent(NotebookDisplayEvent.Type.UPDATE, id,
                immutableMap(data), immutableMap(metadata), false));
    }

    /** Requests clearing the current frontend output area. */
    public void clear(boolean wait) {
        publish(new NotebookDisplayEvent(NotebookDisplayEvent.Type.CLEAR, "",
                Map.of(), Map.of(), wait));
    }

    private void publish(NotebookDisplayEvent event) {
        if (closed) throw new IllegalStateException("Notebook display bridge is closed");
        if (clientOutput == null) {
            events.add(event);
            return;
        }
        synchronized (clientOutput) {
            try {
                clientOutput.writeObject(event);
                clientOutput.flush();
                DataInputStream acknowledgement = new DataInputStream(clientSocket.getInputStream());
                if (acknowledgement.readByte() != 1) {
                    throw new IOException("Display bridge rejected the event");
                }
            } catch (IOException failure) {
                throw new IllegalStateException("Unable to publish notebook display event", failure);
            }
        }
    }

    private void acceptClients() {
        while (!closed && !server.isClosed()) {
            try {
                Socket socket = server.accept();
                socket.setTcpNoDelay(true);
                clients.add(socket);
                Thread worker = new Thread(() -> receiveEvents(socket),
                        "javaland-display-client-" + sessionId);
                worker.setDaemon(true);
                worker.start();
            } catch (IOException failure) {
                if (!closed && !server.isClosed()) {
                    // Keep the listener alive after transient accept failures.
                }
            }
        }
    }

    private void receiveEvents(Socket socket) {
        try (socket;
             DataInputStream handshake = new DataInputStream(socket.getInputStream());
             DataOutputStream acknowledgement = new DataOutputStream(socket.getOutputStream())) {
            byte[] supplied = handshake.readUTF().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] expected = token.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(expected, supplied)) {
                return;
            }
            try (ObjectInputStream input = new ObjectInputStream(socket.getInputStream())) {
                while (!closed) {
                    Object incoming = input.readObject();
                    if (!(incoming instanceof NotebookDisplayEvent event)) {
                        throw new IOException("Unsupported display bridge message");
                    }
                    events.add(event);
                    acknowledgement.writeByte(1);
                    acknowledgement.flush();
                }
            }
        } catch (IOException | ClassNotFoundException ignored) {
            // A JShell reset or shutdown closes its execution-process connection.
        } finally {
            clients.remove(socket);
        }
    }

    List<NotebookDisplayEvent> drainEvents() {
        List<NotebookDisplayEvent> result = new ArrayList<>();
        NotebookDisplayEvent event;
        while ((event = events.poll()) != null) result.add(event);
        return List.copyOf(result);
    }

    String sessionId() { return sessionId; }

    @Override
    public void close() {
        closed = true;
        SESSIONS.remove(sessionId, this);
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
            clients.forEach(socket -> {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            });
        }
        if (clientSocket != null) {
            try {
                clientSocket.close();
            } catch (IOException ignored) {
            }
        }
        events.clear();
    }

    private static Map<String, Object> immutableMap(Map<String, ?> source) {
        Objects.requireNonNull(source, "map must not be null");
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> copy.put(
                Objects.requireNonNull(key, "MIME type must not be null"),
                serializableValue(Objects.requireNonNull(value, "MIME value must not be null"))));
        return Map.copyOf(copy);
    }

    private static Object serializableValue(Object value) {
        if (value instanceof ByteBuffer buffer) {
            ByteBuffer view = buffer.asReadOnlyBuffer();
            byte[] bytes = new byte[view.remaining()];
            view.get(bytes);
            return bytes;
        }
        if (value instanceof byte[] bytes) return bytes.clone();
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                if (!(key instanceof String textKey)) {
                    throw new IllegalArgumentException("MIME metadata map keys must be strings");
                }
                copy.put(textKey, serializableValue(Objects.requireNonNull(item, "MIME value must not be null")));
            });
            return Map.copyOf(copy);
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream()
                    .map(item -> serializableValue(Objects.requireNonNull(item, "MIME value must not be null")))
                    .toList();
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof Character) return value;
        if (value instanceof java.io.Serializable) return value;
        throw new IllegalArgumentException("Unsupported notebook MIME value type: " + value.getClass().getName());
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
