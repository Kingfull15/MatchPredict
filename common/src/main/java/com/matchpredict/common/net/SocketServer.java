package com.matchpredict.common.net;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Shared accept loop used by all three servers. */
public final class SocketServer implements Closeable {
    private static final Logger LOG = Logger.getLogger(SocketServer.class.getName());

    private final ServerSocket serverSocket;
    private final MessageHandler handler;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();

    /** Port 0 picks a free port; see {@link #port()}. */
    public SocketServer(String bindAddress, int port, MessageHandler handler) throws IOException {
        this.serverSocket = new ServerSocket(port, 50, InetAddress.getByName(bindAddress));
        this.handler = handler;
    }

    public void start() {
        Thread thread = new Thread(this::acceptLoop, "accept-" + port());
        thread.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public Set<Connection> connections() {
        return connections;
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                Connection connection = new Connection(new TcpTransport(socket), handler);
                connections.add(connection);
                connection.onClose(() -> connections.remove(connection));
                connection.start();
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    LOG.log(Level.WARNING, "Accept failed", e);
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Connection connection : connections) {
            connection.close();
        }
    }
}
