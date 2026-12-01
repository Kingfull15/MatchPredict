package com.matchpredict.common.net;

import com.matchpredict.common.protocol.Envelope;

public interface MessageHandler {
    /**
     * Handles a request, a push or a packet. For a request the return value becomes the reply.
     * For a packet, returning normally sends the ACK and throwing leaves it unacknowledged.
     */
    Object handle(Connection connection, Envelope message) throws Exception;
}
