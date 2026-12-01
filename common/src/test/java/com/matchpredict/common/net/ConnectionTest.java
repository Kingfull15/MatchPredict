package com.matchpredict.common.net;

import com.matchpredict.common.dto.JoinReply;
import com.matchpredict.common.protocol.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConnectionTest {
    private final AtomicInteger attempts = new AtomicInteger();
    private SocketServer server;
    private Connection client;

    @BeforeEach
    void start() throws IOException {
        server = new SocketServer("127.0.0.1", 0, (connection, message) -> switch (message.type) {
            case "HELLO" -> new JoinReply("hi");
            case "FAIL" -> throw new ServiceException(ErrorCode.LOCKED, "too late");
            case "FLAKY" -> {
                if (attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("first attempt fails");
                }
                yield null;
            }
            default -> null;
        });
        server.start();
        client = Connection.open("127.0.0.1", server.port(), (connection, message) -> null);
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        server.close();
    }

    @Test
    void matchesRepliesAndErrorsToRequests() throws Exception {
        assertEquals("hi", client.request("HELLO", null, JoinReply.class, 2000).leagueName);
        ServiceException error =
                assertThrows(ServiceException.class, () -> client.request("FAIL", null, 2000));
        assertEquals(ErrorCode.LOCKED, error.code());
    }

    @Test
    void packetIsOnlyAcknowledgedWhenHandledAndCanBeResent() throws Exception {
        assertThrows(IOException.class, () -> client.sendPacket("FLAKY", "p1", null, 500));
        client.sendPacket("FLAKY", "p1", null, 2000);
        assertEquals(2, attempts.get());
    }

    @Test
    void waitingCallsFailWhenTheConnectionDrops() throws IOException {
        server.close();
        assertThrows(IOException.class, () -> client.request("HELLO", null, 2000));
    }
}
