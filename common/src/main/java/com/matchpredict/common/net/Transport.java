package com.matchpredict.common.net;

import com.matchpredict.common.protocol.Envelope;

import java.io.Closeable;
import java.io.IOException;

/** The only thing the rest of the code knows about the wire, so TCP can be swapped later. */
public interface Transport extends Closeable {
    void send(Envelope envelope) throws IOException;

    /** Blocks until the next message arrives. */
    Envelope receive() throws IOException;
}
