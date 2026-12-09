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
import java.util.ArrayList;
import java.util.List;

/** Shared accept loop used by all three servers. */
public final class SocketServer implements Closeable {
    private static final Logger LOG = Logger.getLogger(SocketServer.class.getName());

    private final List<ServerSocket> sockets = new ArrayList<>();
    private final MessageHandler handler;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();

    /**
     * Listens on one address, or several separated by commas, all on the same port.
     * Port 0 picks a free port; see {@link #port()}.
     */
    public SocketServer(String bindAddresses, int port, MessageHandler handler) throws IOException {
        this.handler = handler;
        try {
            for (String address : bindAddresses.split(",")) {
                int actual = sockets.isEmpty() ? port : port();
                sockets.add(new ServerSocket(actual, 50, InetAddress.getByName(address.trim())));
            }
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    public void start() {
        for (ServerSocket socket : sockets) {
            Thread thread = new Thread(() -> acceptLoop(socket), "accept-" + port());
            thread.start();
        }
    }

    public int port() {
        return sockets.get(0).getLocalPort();
    }

    public Set<Connection> connections() {
        return connections;
    }

    private void acceptLoop(ServerSocket serverSocket) {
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
        for (ServerSocket socket : sockets) {
            socket.close();
        }
        for (Connection connection : connections) {
            connection.close();
        }
    }
}
