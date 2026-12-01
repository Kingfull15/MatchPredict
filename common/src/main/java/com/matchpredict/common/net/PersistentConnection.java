package com.matchpredict.common.net;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Keeps one server-to-server connection open and reconnects with backoff when it drops. */
public final class PersistentConnection implements Closeable {
    public interface Setup {
        /** Runs after every successful connect, typically to say hello. */
        void onConnected(Connection connection) throws Exception;
    }

    private static final Logger LOG = Logger.getLogger(PersistentConnection.class.getName());
    private static final long MIN_DELAY_MS = 500;
    private static final long MAX_DELAY_MS = 10_000;

    private final String name;
    private final String host;
    private final int port;
    private final MessageHandler handler;
    private final Setup setup;
    private final Thread thread;
    private volatile Connection current;
    private volatile boolean running = true;

    public PersistentConnection(String name, String host, int port, MessageHandler handler, Setup setup) {
        this.name = name;
        this.host = host;
        this.port = port;
        this.handler = handler;
        this.setup = setup;
        this.thread = new Thread(this::run, "persistent-" + name);
        this.thread.setDaemon(true);
    }

    public void start() {
        thread.start();
    }

    /** The ready connection, or an exception if the other server is currently unreachable. */
    public Connection get() throws IOException {
        Connection connection = current;
        if (connection == null || connection.isClosed()) {
            throw new IOException(name + " is not connected");
        }
        return connection;
    }

    private void run() {
        long delay = MIN_DELAY_MS;
        while (running) {
            Connection connection = null;
            try {
                connection = Connection.open(host, port, handler);
                CountDownLatch lost = new CountDownLatch(1);
                connection.onClose(lost::countDown);
                setup.onConnected(connection);
                current = connection;
                LOG.info("Connected to " + name);
                delay = MIN_DELAY_MS;
                lost.await();
                LOG.info("Disconnected from " + name);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                LOG.info("Cannot connect to " + name + ": " + e.getMessage());
            } finally {
                current = null;
                if (connection != null) {
                    connection.close();
                }
            }
            if (!running) {
                return;
            }
            try {
                TimeUnit.MILLISECONDS.sleep(delay);
            } catch (InterruptedException e) {
                return;
            }
            delay = Math.min(delay * 2, MAX_DELAY_MS);
        }
    }

    @Override
    public void close() {
        running = false;
        thread.interrupt();
        Connection connection = current;
        if (connection != null) {
            connection.close();
        }
    }
}
