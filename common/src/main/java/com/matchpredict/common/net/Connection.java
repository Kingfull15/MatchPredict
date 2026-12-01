package com.matchpredict.common.net;

import com.fasterxml.jackson.databind.JsonNode;
import com.matchpredict.common.dto.ErrorBody;
import com.matchpredict.common.protocol.Envelope;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.Json;
import com.matchpredict.common.protocol.MessageType;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Two-way messaging over one transport. A reader thread completes pending requests and ACKs;
 * incoming messages are handled one at a time, in arrival order, on a separate thread, so a
 * handler may itself wait for a reply without blocking the reader.
 */
public final class Connection implements Closeable {
    private static final Logger LOG = Logger.getLogger(Connection.class.getName());

    private final Transport transport;
    private final MessageHandler handler;
    private final Map<String, CompletableFuture<JsonNode>> pendingRequests = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<JsonNode>> pendingPackets = new ConcurrentHashMap<>();
    private final List<Runnable> closeListeners = new CopyOnWriteArrayList<>();
    private final ExecutorService handlerThread = Executors.newSingleThreadExecutor(r -> daemon(r, "handler"));
    private volatile boolean closed;
    /** Free slot for the server to remember who is on the other side. */
    private volatile Object attachment;

    public Connection(Transport transport, MessageHandler handler) {
        this.transport = transport;
        this.handler = handler;
    }

    public static Connection open(String host, int port, MessageHandler handler) throws IOException {
        Connection connection = new Connection(TcpTransport.connect(host, port), handler);
        connection.start();
        return connection;
    }

    public void start() {
        daemon(this::readLoop, "reader").start();
    }

    /** Sends a request and waits for the reply payload. */
    public JsonNode request(String type, Object payload, long timeoutMs) throws IOException, ServiceException {
        String id = UUID.randomUUID().toString();
        return await(pendingRequests, id, new Envelope(type, id, null, Json.tree(payload)), timeoutMs);
    }

    public <T> T request(String type, Object payload, Class<T> replyType, long timeoutMs)
            throws IOException, ServiceException {
        return Json.read(request(type, payload, timeoutMs), replyType);
    }

    /** Sends a packet and waits for its ACK. Safe to repeat with the same packet id. */
    public void sendPacket(String type, String packetId, Object payload, long timeoutMs)
            throws IOException, ServiceException {
        await(pendingPackets, packetId, new Envelope(type, null, packetId, Json.tree(payload)), timeoutMs);
    }

    /** Fire-and-forget message. */
    public void push(String type, Object payload) {
        try {
            send(new Envelope(type, null, null, Json.tree(payload)));
        } catch (IOException e) {
            LOG.fine("Push failed: " + e.getMessage());
        }
    }

    public void onClose(Runnable listener) {
        closeListeners.add(listener);
        if (closed && closeListeners.remove(listener)) {
            listener.run();
        }
    }

    public boolean isClosed() {
        return closed;
    }

    public Object attachment() {
        return attachment;
    }

    public void attach(Object value) {
        this.attachment = value;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        try {
            transport.close();
        } catch (IOException ignored) {
            // Already unusable.
        }
        IOException cause = new IOException("Connection closed");
        for (CompletableFuture<JsonNode> future : pendingRequests.values()) {
            future.completeExceptionally(cause);
        }
        for (CompletableFuture<JsonNode> future : pendingPackets.values()) {
            future.completeExceptionally(cause);
        }
        handlerThread.shutdown();
        for (Runnable listener : closeListeners) {
            if (closeListeners.remove(listener)) {
                listener.run();
            }
        }
    }

    private JsonNode await(Map<String, CompletableFuture<JsonNode>> pending, String id, Envelope envelope,
                           long timeoutMs) throws IOException, ServiceException {
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        if (pending.putIfAbsent(id, future) != null) {
            throw new IOException("Already waiting for " + id);
        }
        try {
            if (closed) {
                throw new IOException("Connection closed");
            }
            send(envelope);
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("No reply to " + envelope.type + " within " + timeoutMs + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for " + envelope.type);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ServiceException) {
                throw (ServiceException) e.getCause();
            }
            throw new IOException(e.getCause().getMessage(), e.getCause());
        } finally {
            pending.remove(id, future);
        }
    }

    private void send(Envelope envelope) throws IOException {
        try {
            transport.send(envelope);
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    private void readLoop() {
        try {
            while (!closed) {
                dispatch(transport.receive());
            }
        } catch (EOFException e) {
            LOG.fine("Peer closed the connection");
        } catch (IOException e) {
            if (!closed) {
                LOG.log(Level.INFO, "Connection lost: {0}", e.getMessage());
            }
        } catch (RejectedExecutionException e) {
            LOG.fine("Message arrived while closing");
        } finally {
            close();
        }
    }

    private void dispatch(Envelope message) {
        switch (message.type) {
            case MessageType.RESPONSE:
            case MessageType.ERROR: {
                CompletableFuture<JsonNode> future =
                        message.requestId == null ? null : pendingRequests.get(message.requestId);
                if (future == null) {
                    return;
                }
                if (MessageType.RESPONSE.equals(message.type)) {
                    future.complete(message.payload);
                } else {
                    String code = ErrorCode.INTERNAL;
                    String text = code;
                    if (message.payload != null) {
                        code = message.payload.path("code").asText(code);
                        text = message.payload.path("message").asText(code);
                    }
                    future.completeExceptionally(new ServiceException(code, text));
                }
                return;
            }
            case MessageType.ACK: {
                CompletableFuture<JsonNode> future =
                        message.packetId == null ? null : pendingPackets.get(message.packetId);
                if (future != null) {
                    future.complete(null);
                }
                return;
            }
            default:
                handlerThread.execute(() -> handle(message));
        }
    }

    private void handle(Envelope message) {
        try {
            Object result;
            try {
                result = handler.handle(this, message);
            } catch (ServiceException e) {
                reply(message, e.code(), e.getMessage());
                return;
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Failed to handle " + message.type, e);
                reply(message, ErrorCode.INTERNAL, "Internal error");
                return;
            }
            if (message.packetId != null) {
                send(new Envelope(MessageType.ACK, null, message.packetId, null));
            } else if (message.requestId != null) {
                send(new Envelope(MessageType.RESPONSE, message.requestId, null, Json.tree(result)));
            }
        } catch (IOException e) {
            LOG.fine("Could not reply: " + e.getMessage());
        }
    }

    private void reply(Envelope request, String code, String text) throws IOException {
        if (request.requestId != null) {
            send(new Envelope(MessageType.ERROR, request.requestId, null, Json.tree(new ErrorBody(code, text))));
        }
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, "connection-" + name);
        thread.setDaemon(true);
        return thread;
    }
}
