package com.matchpredict.common.net;

import com.matchpredict.common.protocol.Envelope;
import com.matchpredict.common.protocol.FrameCodec;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class TcpTransport implements Transport {
    private static final int CONNECT_TIMEOUT_MS = 5000;

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    public TcpTransport(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    public static TcpTransport connect(String host, int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            return new TcpTransport(socket);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    @Override
    public synchronized void send(Envelope envelope) throws IOException {
        FrameCodec.write(out, envelope);
    }

    @Override
    public Envelope receive() throws IOException {
        return FrameCodec.read(in);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
