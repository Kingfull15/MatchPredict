package com.matchpredict.common.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Frame: 4-byte big-endian length, then a UTF-8 JSON body. */
public final class FrameCodec {
    public static final int MAX_FRAME_BYTES = 1024 * 1024;

    private FrameCodec() {
    }

    public static void write(DataOutputStream out, Envelope envelope) throws IOException {
        byte[] body = Json.MAPPER.writeValueAsBytes(envelope);
        if (body.length > MAX_FRAME_BYTES) {
            throw new IOException("Frame too large: " + body.length);
        }
        out.writeInt(body.length);
        out.write(body);
        out.flush();
    }

    /** Blocks until a whole frame arrives. Throws EOFException when the peer closes. */
    public static Envelope read(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length <= 0 || length > MAX_FRAME_BYTES) {
            throw new IOException("Invalid frame length: " + length);
        }
        byte[] body = new byte[length];
        in.readFully(body);
        Envelope envelope = Json.MAPPER.readValue(body, Envelope.class);
        if (envelope == null || envelope.type == null) {
            throw new IOException("Frame without a message type");
        }
        return envelope;
    }
}
