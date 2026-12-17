package org.manictime.plugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

// Sends pages only to the ManicTimes that prove the key of the public-key file, and seals each page. Without the file,
// the plugin sends nothing. Each ManicTime of the user listens on one of the ports and gets the pages.
public final class ServerManager {
    private static final int FIRST_PORT = 42870;
    private static final int PORT_COUNT = 10;
    private static final long REFRESH_PERIOD_MS = 60000;
    // ManicTime drops a message that comes right after the connection opens.
    private static final long REQUEST_DELAY_MS = 100;
    // A listener that never proves itself would keep its port until the connection closes.
    private static final long PROOF_TIMEOUT_MS = 10000;
    // ManicTime's answer has some hundred characters. A longer message is not an answer.
    private static final int MAX_MESSAGE_LENGTH = 64 * 1024;

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ManicTime plugin");
        thread.setDaemon(true);
        return thread;
    });
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    private final Path keyPath;
    private final Map<Integer, Connection> connections = new ConcurrentHashMap<>();
    private volatile String publicKey;
    private volatile String lastPage;

    public ServerManager() {
        this(PublicKeyFile.defaultPath());
    }

    // The tests give the path of a key file in a temporary folder.
    ServerManager(Path keyPath) {
        this.keyPath = keyPath;
        SCHEDULER.scheduleAtFixedRate(this::refreshServers, 0, REFRESH_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    // Reads the key again each time, because ManicTime can start after the IDE.
    public synchronized void refreshServers() {
        String key = PublicKeyFile.read(keyPath);
        if (!Objects.equals(key, publicKey)) {
            publicKey = key;
            connections.values().forEach(Connection::drop);
        }
        if (key == null) {
            return;
        }

        for (int index = 0; index < PORT_COUNT; index++) {
            connect(FIRST_PORT + index, key);
        }
    }

    public void send(Object processName, Object processId, Object documentType, Object document, Object documentGroup) {
        String page = createPage(processName, processId, documentType, document, documentGroup);
        lastPage = page;
        for (Connection connection : connections.values()) {
            connection.sendPage(page);
        }
    }

    public String getServerInfo() {
        if (publicKey == null) {
            return "The plugin can't read the key of ManicTime and sends nothing. ManicTime 2027.1 or later must run.";
        }

        String ports = connections.values().stream()
                .filter(connection -> connection.isProven)
                .map(connection -> connection.port)
                .sorted()
                .map(String::valueOf)
                .collect(Collectors.joining(", "));
        return ports.isEmpty()
                ? "ManicTime client is not connected."
                : "ManicTime client is connected on port(s): " + ports + ".";
    }

    private void connect(int port, String key) {
        if (connections.containsKey(port)) {
            return;
        }

        Handshake handshake;
        try {
            handshake = new Handshake(key);
        } catch (GeneralSecurityException e) {
            return;
        }

        Connection connection = new Connection(port, handshake);
        if (connections.putIfAbsent(port, connection) != null) {
            return;
        }

        HTTP_CLIENT.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/manictime-document/"), connection)
                .whenComplete((webSocket, error) -> {
                    if (error != null) {
                        connection.drop();
                    }
                });
    }

    private static String createPage(Object processName, Object processId, Object documentType, Object document,
                                     Object documentGroup) {
        String id = processId instanceof Number ? processId.toString() : Json.quote(processId);
        return "{\"ProcessName\":" + Json.quote(processName)
                + ",\"ProcessId\":" + id
                + ",\"DocumentType\":" + Json.quote(documentType)
                + ",\"Document\":" + Json.quote(document)
                + ",\"DocumentGroup\":" + Json.quote(documentGroup) + "}";
    }

    // One connection to a port. It sends pages only after the listener proves the key.
    private class Connection implements WebSocket.Listener {
        final int port;
        private final Handshake handshake;
        private final StringBuilder message = new StringBuilder();
        private WebSocket webSocket;
        private CompletableFuture<Void> sending = CompletableFuture.completedFuture(null);
        private boolean isAnswered;
        private boolean isDropped;
        volatile boolean isProven;

        Connection(int port, Handshake handshake) {
            this.port = port;
            this.handshake = handshake;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            synchronized (this) {
                this.webSocket = webSocket;
                // Dropped while it connected, for example because the key changed.
                if (isDropped) {
                    webSocket.abort();
                    return;
                }
            }
            webSocket.request(1);
            SCHEDULER.schedule(() -> queue(handshake.request()), REQUEST_DELAY_MS, TimeUnit.MILLISECONDS);
            SCHEDULER.schedule(() -> {
                if (!isProven) {
                    drop();
                }
            }, PROOF_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        }

        // Without request(1), no later message, close or error arrives.
        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            message.append(data);
            if (message.length() > MAX_MESSAGE_LENGTH) {
                drop();
                return null;
            }
            if (last) {
                String text = message.toString();
                message.setLength(0);
                onAnswer(text);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            drop();
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            drop();
        }

        // Only the first message is the answer. A listener that doesn't prove the key gets no page.
        private synchronized void onAnswer(String text) {
            if (isAnswered || isDropped) {
                return;
            }

            isAnswered = true;
            if (!handshake.accept(text)) {
                drop();
                return;
            }

            isProven = true;
            String page = lastPage;
            if (page != null) {
                sendPage(page);
            }
        }

        synchronized void sendPage(String page) {
            if (!isProven || isDropped) {
                return;
            }

            try {
                queue(handshake.seal(page));
            } catch (GeneralSecurityException e) {
                drop();
            }
        }

        // The socket sends one message at a time, and ManicTime opens the pages in the order they were sealed.
        private synchronized void queue(String text) {
            if (isDropped) {
                return;
            }

            WebSocket socket = webSocket;
            sending = sending
                    .thenCompose(ignored -> socket.sendText(text, true))
                    .<Void>thenApply(ignored -> null)
                    .exceptionally(error -> {
                        drop();
                        return null;
                    });
        }

        // Frees the port at once, so the next refresh connects again. The close frame tells ManicTime that the plugin
        // closed the connection; the abort ends a connection whose listener doesn't answer the close.
        synchronized void drop() {
            if (isDropped) {
                return;
            }

            isDropped = true;
            isProven = false;
            connections.remove(port, this);
            WebSocket socket = webSocket;
            if (socket != null) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "");
                SCHEDULER.schedule(socket::abort, 1, TimeUnit.SECONDS);
            }
        }
    }
}
