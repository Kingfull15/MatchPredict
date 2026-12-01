package com.matchpredict.common.protocol;

import com.matchpredict.common.dto.LoginRequest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FrameCodecTest {
    @Test
    void writesLengthPrefixedFramesThatReadBackInOrder() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        FrameCodec.write(out, new Envelope("LOGIN", "1", null, Json.tree(new LoginRequest("Ана", "secret"))));
        int firstLength = bytes.size();
        FrameCodec.write(out, new Envelope("ACK", null, "p1", null));

        DataInputStream in = input(bytes.toByteArray());
        assertEquals(firstLength - 4, input(bytes.toByteArray()).readInt());
        Envelope first = FrameCodec.read(in);
        assertEquals("LOGIN", first.type);
        assertEquals("Ана", Json.read(first.payload, LoginRequest.class).username);
        assertEquals("p1", FrameCodec.read(in).packetId);
        assertThrows(EOFException.class, () -> FrameCodec.read(in));
    }

    @Test
    void rejectsImpossibleLengthsAndCutOffFrames() {
        assertThrows(IOException.class, () -> FrameCodec.read(input(new byte[] {0x7f, 0, 0, 0})));
        assertThrows(IOException.class, () -> FrameCodec.read(input(new byte[] {-1, -1, -1, -1})));
        assertThrows(EOFException.class, () -> FrameCodec.read(input(new byte[] {0, 0, 0, 9, '{'})));
    }

    private static DataInputStream input(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }
}
