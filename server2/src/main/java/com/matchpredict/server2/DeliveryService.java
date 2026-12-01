package com.matchpredict.server2;

import com.matchpredict.common.net.Connection;
import com.matchpredict.common.protocol.Json;

import java.io.Closeable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Sends each connected league server its queued packets, oldest first. A packet leaves the
 * queue only after the league server acknowledges it.
 */
final class DeliveryService implements Closeable {
    private static final Logger LOG = Logger.getLogger(DeliveryService.class.getName());
    private static final long ACK_TIMEOUT_MS = 10_000;
    private static final long RETRY_SECONDS = 3;

    private static final class Link {
        final Connection connection;
        /** One thread per league keeps its packets in order without delaying other leagues. */
        final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();

        Link(Connection connection) {
            this.connection = connection;
        }
    }

    private final LeagueRepository leagues;
    private final Map<Integer, Link> links = new ConcurrentHashMap<>();

    DeliveryService(LeagueRepository leagues) {
        this.leagues = leagues;
    }

    void connected(int leagueId, Connection connection) {
        Link link = new Link(connection);
        Link previous = links.put(leagueId, link);
        if (previous != null) {
            previous.worker.shutdownNow();
        }
        link.worker.scheduleWithFixedDelay(() -> drain(leagueId, link), 0, RETRY_SECONDS, TimeUnit.SECONDS);
        connection.onClose(() -> {
            links.remove(leagueId, link);
            link.worker.shutdownNow();
        });
    }

    /** Call after queuing a packet so it goes out without waiting for the next retry. */
    void wake(int leagueId) {
        Link link = links.get(leagueId);
        if (link != null) {
            try {
                link.worker.execute(() -> drain(leagueId, link));
            } catch (RejectedExecutionException e) {
                LOG.fine("League " + leagueId + " disconnected; the packet stays queued");
            }
        }
    }

    private void drain(int leagueId, Link link) {
        try {
            LeagueRepository.QueuedPacket packet;
            while (!link.connection.isClosed() && (packet = leagues.nextPacket(leagueId)) != null) {
                link.connection.sendPacket(packet.type(), packet.packetId(),
                        Json.MAPPER.readTree(packet.payload()), ACK_TIMEOUT_MS);
                leagues.removePacket(packet.id());
            }
        } catch (Exception e) {
            LOG.info("Delivery to league " + leagueId + " failed, will retry: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        links.values().forEach(link -> link.worker.shutdownNow());
        links.clear();
    }
}
