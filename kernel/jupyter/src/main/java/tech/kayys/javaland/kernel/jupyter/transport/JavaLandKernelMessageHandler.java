package tech.kayys.javaland.kernel.jupyter.transport;

import org.dflib.jjava.jupyter.kernel.LanguageInfo;
import org.dflib.jjava.jupyter.kernel.ReplacementOptions;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import tech.kayys.javaland.kernel.jupyter.JavaLandKernel;
import tech.kayys.javaland.runtime.JavaExecutionSession;
import tech.kayys.javaland.kernel.jupyter.NotebookExecutionResult;
import tech.kayys.javaland.kernel.jupyter.NotebookDisplayEvent;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import tech.kayys.javaland.protocol.jupyter.JupyterMessage;
import tech.kayys.javaland.protocol.jupyter.JupyterMessageHeader;
import tech.kayys.javaland.transport.jupyter.zmq.JupyterZmqChannel;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Protocol adapter for the feature-rich JavaLand notebook kernel.
 *
 * <p>Unlike {@link JupyterExecutionMessageHandler}, this adapter delegates evaluation,
 * magic dispatch, completion and lifecycle to {@link JavaLandKernel}. It deliberately
 * does not replace the active launcher yet; stream capture and the remaining notebook
 * protocol features must be migrated before that switch.</p>
 */
public final class JavaLandKernelMessageHandler implements JupyterAsyncMessageHandler, AutoCloseable {
    private static final String PROTOCOL_VERSION = "5.3";
    private static final String IMPLEMENTATION_VERSION = "0.1.0";
    private static final List<String> DISPLAY_MIME_TYPES = List.of(
            "text/plain", "text/html", "text/markdown", "text/latex",
            "application/json", "application/javascript",
            "image/png", "image/jpeg", "image/gif", "image/svg+xml", "audio/wav");

    private volatile JavaLandKernel kernel;
    private final JupyterStdinInputStream stdin;
    private final ConcurrentLinkedQueue<JupyterOutboundMessage> asyncMessages = new ConcurrentLinkedQueue<>();
    private final NotebookDisplayPublisher displayPublisher = new NotebookDisplayPublisher();
    private final AtomicReference<JupyterInboundMessage> activeExecution = new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicBoolean closed =
            new java.util.concurrent.atomic.AtomicBoolean();
    private volatile boolean restartOnShutdown;
    private int executionCount;
    private final Map<Integer, String> history = new LinkedHashMap<>();

    public JavaLandKernelMessageHandler() {
        this.stdin = new JupyterStdinInputStream(this::requestInput);
        this.kernel = null;
    }

    /** Creates a handler around an externally managed kernel without notebook stdin injection. */
    public JavaLandKernelMessageHandler(JavaLandKernel kernel) {
        this.kernel = Objects.requireNonNull(kernel, "kernel must not be null");
        this.stdin = null;
    }

    private JavaLandKernel kernel() {
        JavaLandKernel current = kernel;
        if (current != null) return current;
        synchronized (this) {
            current = kernel;
            if (current == null) {
                if (closed.get()) throw new IllegalStateException("Jupyter kernel handler is closed");
                current = new JavaLandKernel(stdin);
                kernel = current;
            }
            return current;
        }
    }

    private void requestInput(String prompt, boolean password) {
        JupyterInboundMessage parent = activeExecution.get();
        if (parent == null || stdin == null) {
            throw new IllegalStateException("No active notebook execution can receive input");
        }
        asyncMessages.add(outbound(parent, JupyterZmqChannel.STDIN, parent.identities(),
                "input_request", Map.of("prompt", prompt, "password", password)));
    }

    /**
     * Publishes a rich IOPub display associated with the supplied notebook request.
     * The returned identifier can be used with {@link #updateDisplay}.
     */
    public NotebookDisplayPublisher.PublishedDisplay publishDisplay(
            JupyterInboundMessage parent,
            Map<String, Object> data,
            Map<String, Object> metadata) {
        return displayPublisher.display(parent, data, metadata);
    }

    /** Updates a display previously published by this handler. */
    public JupyterOutboundMessage updateDisplay(
            JupyterInboundMessage parent,
            String displayId,
            Map<String, Object> data,
            Map<String, Object> metadata) {
        return displayPublisher.updateDisplay(parent, displayId, data, metadata);
    }

    /** Clears the frontend output area and invalidates this handler's display identifiers. */
    public JupyterOutboundMessage clearOutput(JupyterInboundMessage parent, boolean wait) {
        return displayPublisher.clearOutput(parent, wait);
    }

    @Override
    public List<JupyterOutboundMessage> drainAsyncMessages() {
        List<JupyterOutboundMessage> drained = new ArrayList<>();
        JupyterOutboundMessage message;
        while ((message = asyncMessages.poll()) != null) {
            drained.add(message);
        }
        return List.copyOf(drained);
    }

    @Override
    public List<JupyterOutboundMessage> handle(JupyterInboundMessage inbound) throws Exception {
        Objects.requireNonNull(inbound, "inbound must not be null");
        if (closed.get()) {
            return List.of();
        }
        if (inbound.channel() == JupyterZmqChannel.STDIN) {
            if (!"input_reply".equals(inbound.message().header().messageType()) || stdin == null) {
                return List.of();
            }
            JupyterInboundMessage execution = activeExecution.get();
            Object parentId = inbound.message().parentHeader().get("msg_id");
            String activeId = execution == null ? "<none>" : execution.message().header().messageId();
            Object value = inbound.message().content().get("value");
            JupyterDiagnostics.log("STDIN input_reply parentId=%s activeExecution=%s valuePresent=%s",
                    parentId, activeId, value instanceof String);
            // Jupyter clients commonly send input_reply with an empty parent_header.
            // The single active Shell execution is the correlation boundary; when a
            // client does include msg_id, reject only an explicit mismatch.
            if (execution == null || (parentId != null && !activeId.equals(parentId))) {
                JupyterDiagnostics.log("ignoring STDIN input_reply: no matching active execution");
                return List.of();
            }
            boolean accepted = stdin.submitIfPending(stringValue(value, ""));
            JupyterDiagnostics.log("STDIN input_reply delivered=%s", accepted);
            return List.of();
        }
        if (inbound.channel() == JupyterZmqChannel.CONTROL) {
            return switch (inbound.message().header().messageType()) {
                case "interrupt_request" -> {
                    if (stdin != null) {
                        stdin.cancelPending();
                    }
                    kernel().interrupt();
                    yield List.of(outbound(inbound, JupyterZmqChannel.CONTROL, inbound.identities(),
                            "interrupt_reply", Map.of()));
                }
                case "shutdown_request" -> {
                    restartOnShutdown = booleanValue(
                            inbound.message().content().get("restart"), false);
                    if (stdin != null) {
                        stdin.cancelPending();
                    }
                    kernel().interrupt();
                    yield List.of(outbound(inbound, JupyterZmqChannel.CONTROL, inbound.identities(),
                            "shutdown_reply", Map.of("restart", restartOnShutdown)));
                }
                default -> List.of();
            };
        }
        if (inbound.channel() != JupyterZmqChannel.SHELL) {
            return List.of();
        }

        return switch (inbound.message().header().messageType()) {
            case "kernel_info_request" -> List.of(reply(inbound, "kernel_info_reply", kernelInfo()));
            case "execute_request" -> execute(inbound);
            case "complete_request" -> complete(inbound);
            case "inspect_request" -> inspect(inbound);
            case "is_complete_request" -> isComplete(inbound);
            case "history_request" -> history(inbound);
            default -> List.of();
        };
    }

    private List<JupyterOutboundMessage> execute(JupyterInboundMessage inbound) {
        activeExecution.set(inbound);
        try {
            return executeActive(inbound);
        } finally {
            activeExecution.compareAndSet(inbound, null);
        }
    }

    private List<JupyterOutboundMessage> executeActive(JupyterInboundMessage inbound) {
        Map<String, Object> request = inbound.message().content();
        String code = stringValue(request.get("code"), "");
        boolean silent = booleanValue(request.get("silent"), false);
        boolean storeHistory = booleanValue(request.get("store_history"), true);
        int count = storeHistory && !silent ? ++executionCount : executionCount;
        if (storeHistory && !silent) {
            history.put(count, code);
        }
        List<JupyterOutboundMessage> messages = new ArrayList<>();
        messages.add(iopub(inbound, "status", Map.of("execution_state", "busy")));
        if (!silent) {
            messages.add(iopub(inbound, "execute_input",
                    Map.of("code", code, "execution_count", count)));
        }

        try {
            NotebookExecutionResult execution = kernel().evalWithOutput(code);
            if (!silent) {
                publishStream(messages, inbound, "stdout", execution.stdout());
                publishStream(messages, inbound, "stderr", execution.stderr());
            }

            if (!silent) {
                publishDisplayEvents(messages, inbound, execution.displayEvents());
            }

            if (execution.successful()) {
                DisplayData result = execution.displayData();
                if (!silent && result != null && !DISPLAY_MIME_TYPES.stream()
                        .allMatch(mime -> dataFor(result, mime) == null)) {
                    JupyterMimeBundle bundle = JupyterMimeBundle.from(displayData(result));
                    Map<String, Object> content = new LinkedHashMap<>();
                    content.put("execution_count", count);
                    content.put("data", bundle.data());
                    content.put("metadata", Map.of());
                    if (!bundle.bufferPaths().isEmpty()) {
                        content.put("buffer_paths", bundle.bufferPaths());
                    }
                    messages.add(iopub(inbound, "execute_result", content, bundle.buffers()));
                }
                messages.add(reply(inbound, "execute_reply", Map.of(
                        "status", "ok", "execution_count", count,
                        "payload", List.of(), "user_expressions", Map.of())));
            } else {
                Exception failure = execution.failure();
                String name = failure.getClass().getSimpleName();
                String value = failure.getMessage() == null ? "" : failure.getMessage();
                if (!silent) {
                    messages.add(iopub(inbound, "error", Map.of(
                            "ename", name, "evalue", value,
                            "traceback", List.of(name + ": " + value))));
                }
                messages.add(reply(inbound, "execute_reply", Map.of(
                        "status", "error", "execution_count", count,
                        "ename", name, "evalue", value,
                        "traceback", List.of(name + ": " + value),
                        "payload", List.of(), "user_expressions", Map.of())));
            }
        } catch (Exception failure) {
            String name = failure.getClass().getSimpleName();
            String value = failure.getMessage() == null ? "" : failure.getMessage();
            if (!silent) {
                messages.add(iopub(inbound, "error", Map.of(
                        "ename", name, "evalue", value,
                        "traceback", List.of(name + ": " + value))));
            }
            messages.add(reply(inbound, "execute_reply", Map.of(
                    "status", "error", "execution_count", count,
                    "ename", name, "evalue", value,
                    "traceback", List.of(name + ": " + value),
                    "payload", List.of(), "user_expressions", Map.of())));
        }
        messages.add(iopub(inbound, "status", Map.of("execution_state", "idle")));
        return List.copyOf(messages);
    }

    private void publishDisplayEvents(
            List<JupyterOutboundMessage> messages,
            JupyterInboundMessage inbound,
            List<NotebookDisplayEvent> events) {
        for (NotebookDisplayEvent event : events) {
            switch (event.type()) {
                case DISPLAY -> messages.add(displayPublisher.display(
                        inbound, event.displayId(), event.data(), event.metadata()).message());
                case UPDATE -> messages.add(displayPublisher.updateDisplay(
                        inbound, event.displayId(), event.data(), event.metadata()));
                case CLEAR -> messages.add(displayPublisher.clearOutput(inbound, event.waitForClear()));
            }
        }
    }

    private static void publishStream(
            List<JupyterOutboundMessage> messages,
            JupyterInboundMessage inbound,
            String name,
            String text) {
        if (text != null && !text.isEmpty()) {
            messages.add(iopub(inbound, "stream", Map.of("name", name, "text", text)));
        }
    }

    private List<JupyterOutboundMessage> inspect(JupyterInboundMessage inbound) {
        Map<String, Object> request = inbound.message().content();
        String code = stringValue(request.get("code"), "");
        int cursor = integerValue(request.get("cursor_pos"), code.length());
        int boundedCursor = Math.max(0, Math.min(cursor, code.length()));
        int detailLevel = integerValue(request.get("detail_level"), 0);
        List<JavaExecutionSession.InspectionEntry> entries =
                kernel().inspectEntries(code, boundedCursor, detailLevel > 0);
        if (entries.isEmpty()) {
            return List.of(reply(inbound, "inspect_reply", Map.of(
                    "status", "ok", "found", false, "data", Map.of(), "metadata", Map.of())));
        }

        String text = entries.stream()
                .map(entry -> entry.javadoc() == null || entry.javadoc().isBlank()
                        ? entry.signature()
                        : entry.signature() + System.lineSeparator() + entry.javadoc())
                .distinct()
                .collect(java.util.stream.Collectors.joining(
                        System.lineSeparator() + System.lineSeparator()));
        return List.of(reply(inbound, "inspect_reply", Map.of(
                "status", "ok", "found", true,
                "data", Map.of("text/plain", text), "metadata", Map.of())));
    }

    private List<JupyterOutboundMessage> complete(JupyterInboundMessage inbound) throws Exception {
        Map<String, Object> request = inbound.message().content();
        String code = stringValue(request.get("code"), "");
        int cursor = integerValue(request.get("cursor_pos"), code.length());
        int boundedCursor = Math.max(0, Math.min(cursor, code.length()));
        ReplacementOptions options = kernel().complete(code, boundedCursor);
        List<String> matches = options == null ? List.of() : options.getReplacements();
        int cursorStart = options == null ? boundedCursor : options.getSourceStart();
        int cursorEnd = options == null ? boundedCursor : options.getSourceEnd();
        return List.of(reply(inbound, "complete_reply", Map.of(
                "status", "ok", "matches", matches,
                "cursor_start", cursorStart, "cursor_end", cursorEnd,
                "metadata", Map.of())));
    }

    private List<JupyterOutboundMessage> isComplete(JupyterInboundMessage inbound) {
        String code = stringValue(inbound.message().content().get("code"), "");
        String status = kernel().isComplete(code);
        Map<String, Object> content = status == null || status.isBlank()
                ? Map.of("status", "incomplete", "indent", "    ")
                : Map.of("status", "complete");
        return List.of(reply(inbound, "is_complete_reply", content));
    }

    /**
     * Returns the in-memory input history for this kernel session.
     *
     * <p>History is scoped to this handler instance and contains only requests whose
     * {@code store_history} flag was true. Output history is not advertised because
     * the kernel does not yet retain a stable textual representation of rich results.</p>
     */
    private List<JupyterOutboundMessage> history(JupyterInboundMessage inbound) {
        Map<String, Object> request = inbound.message().content();
        String access = stringValue(request.get("hist_access_type"), "tail");
        boolean unique = booleanValue(request.get("unique"), false);
        List<List<Object>> entries = new ArrayList<>();
        switch (access) {
            case "tail" -> {
                int limit = Math.max(0, integerValue(request.get("n"), 10));
                List<Map.Entry<Integer, String>> all = new ArrayList<>(history.entrySet());
                int start = Math.max(0, all.size() - limit);
                appendHistory(entries, all.subList(start, all.size()), unique);
            }
            case "range" -> {
                int start = Math.max(1, integerValue(request.get("start"), 1));
                int stop = Math.max(start, integerValue(request.get("stop"), executionCount + 1));
                List<Map.Entry<Integer, String>> matching = history.entrySet().stream()
                        .filter(entry -> entry.getKey() >= start && entry.getKey() < stop)
                        .toList();
                appendHistory(entries, matching, unique);
            }
            case "search" -> {
                String pattern = stringValue(request.get("pattern"), ".*")
                        .replace("%", ".*");
                java.util.regex.Pattern primary;
                java.util.regex.Pattern compatibility = null;
                try {
                    primary = java.util.regex.Pattern.compile(pattern);
                    // Some clients pass an already JSON-escaped regex. Accept that
                    // representation as well as the normal Jupyter regex form.
                    if (pattern.contains("\\\\")) {
                        compatibility = java.util.regex.Pattern.compile(pattern.replace("\\\\", "\\"));
                    }
                } catch (java.util.regex.PatternSyntaxException invalidPattern) {
                    return List.of(reply(inbound, "history_reply", Map.of("history", List.of())));
                }
                java.util.regex.Pattern alternate = compatibility;
                List<Map.Entry<Integer, String>> matching = history.entrySet().stream()
                        .filter(entry -> primary.matcher(entry.getValue()).find()
                                || (alternate != null && alternate.matcher(entry.getValue()).find()))
                        .toList();
                int limit = Math.max(0, integerValue(request.get("n"), matching.size()));
                appendHistory(entries, matching.subList(0, Math.min(limit, matching.size())), unique);
            }
            default -> {
                return List.of(reply(inbound, "history_reply", Map.of("history", List.of())));
            }
        }
        return List.of(reply(inbound, "history_reply", Map.of("history", entries)));
    }

    private static void appendHistory(
            List<List<Object>> target,
            List<Map.Entry<Integer, String>> source,
            boolean unique) {
        java.util.Set<String> seen = unique ? new java.util.HashSet<>() : null;
        for (Map.Entry<Integer, String> entry : source) {
            if (seen != null && !seen.add(entry.getValue())) {
                continue;
            }
            target.add(List.of(0, entry.getKey(), entry.getValue()));
        }
    }

    private Map<String, Object> kernelInfo() {
        Map<String, Object> languageInfo = new LinkedHashMap<>();
        languageInfo.put("name", "java");
        languageInfo.put("version", Runtime.version().toString());
        languageInfo.put("mimetype", "text/x-java-source");
        languageInfo.put("file_extension", ".jshell");
        languageInfo.put("pygments_lexer", "java");
        languageInfo.put("codemirror_mode", "java");
        languageInfo.put("nbconvert_exporter", "script");
        return Map.of(
                "protocol_version", PROTOCOL_VERSION,
                "implementation", "javaland",
                "implementation_version", IMPLEMENTATION_VERSION,
                "language_info", languageInfo,
                "banner", "JavaLand Kernel — Java " + Runtime.version()
                        + "\nOptional ML libraries on classpath"
                        + "\nFramework classes are available when their libraries are added to the session"
                        + "\nUse JavaLand's generic JShell and notebook helpers",
                "help_links", List.of());
    }

    private static Map<String, Object> displayData(DisplayData display) {
        Map<String, Object> data = new LinkedHashMap<>();
        for (String mime : DISPLAY_MIME_TYPES) {
            Object value = dataFor(display, mime);
            if (value != null) {
                data.put(mime, value);
            }
        }
        if (!data.containsKey("text/plain")) {
            data.put("text/plain", "");
        }
        return data;
    }

    private static Object dataFor(DisplayData display, String mime) {
        return display.getData(MIMEType.parse(mime));
    }

    private static JupyterOutboundMessage reply(
            JupyterInboundMessage inbound, String type, Map<String, Object> content) {
        return outbound(inbound, JupyterZmqChannel.SHELL, inbound.identities(), type, content);
    }

    private static JupyterOutboundMessage iopub(
            JupyterInboundMessage inbound, String type, Map<String, Object> content) {
        return iopub(inbound, type, content, List.of());
    }

    private static JupyterOutboundMessage iopub(
            JupyterInboundMessage inbound, String type, Map<String, Object> content,
            List<byte[]> buffers) {
        String topic = type + "." + inbound.message().header().session();
        return outbound(inbound, JupyterZmqChannel.IOPUB,
                List.of(topic.getBytes(StandardCharsets.UTF_8)), type, content, buffers);
    }

    private static JupyterOutboundMessage outbound(
            JupyterInboundMessage inbound, JupyterZmqChannel channel, List<byte[]> identities,
            String type, Map<String, Object> content) {
        return outbound(inbound, channel, identities, type, content, List.of());
    }

    private static JupyterOutboundMessage outbound(
            JupyterInboundMessage inbound, JupyterZmqChannel channel, List<byte[]> identities,
            String type, Map<String, Object> content, List<byte[]> buffers) {
        JupyterMessageHeader request = inbound.message().header();
        JupyterMessageHeader header = new JupyterMessageHeader(
                UUID.randomUUID().toString(), request.username(), request.session(),
                Instant.now().toString(), type, PROTOCOL_VERSION);
        Map<String, Object> parent = Map.of(
                "msg_id", request.messageId(), "username", request.username(),
                "session", request.session(), "date", request.date(),
                "msg_type", request.messageType(), "version", request.version());
        return new JupyterOutboundMessage(channel, identities,
                new JupyterMessage(header, parent, Map.of(), content, buffers));
    }

    private static String stringValue(Object value, String fallback) {
        return value instanceof String text ? text : fallback;
    }

    private static int integerValue(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static boolean booleanValue(Object value, boolean fallback) {
        return value instanceof Boolean flag ? flag : fallback;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (stdin != null) {
                stdin.close();
            }
            synchronized (this) {
                JavaLandKernel initialized = kernel;
                if (initialized != null) initialized.onShutdown(restartOnShutdown);
            }
        }
    }
}
