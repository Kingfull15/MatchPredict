package com.matchpredict.server1.football;

import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Against a local stand-in that answers like football-data.org v4. */
class FootballDataMatchSourceTest {
    private final Map<String, String> bodies = new ConcurrentHashMap<>();
    private final List<String> keys = new ArrayList<>();
    private HttpServer server;
    private FootballDataMatchSource source;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v4/", exchange -> {
            keys.add(exchange.getRequestHeaders().getFirst("X-Auth-Token"));
            String body = bodies.get(exchange.getRequestURI().getPath());
            byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(body == null ? 403 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        source = new FootballDataMatchSource("test-key", Clock.systemUTC(),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v4/"));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void picksTheMatchesOfTheSkopjeDate() throws Exception {
        // 23:30 UTC on 1 December is already 2 December in Skopje.
        bodies.put("/v4/competitions/PL/matches", matches(
                match(1, "2026-12-01T23:30:00Z", "TIMED", ""),
                match(2, "2026-12-02T20:00:00Z", "TIMED", ""),
                match(3, "2026-12-02T23:30:00Z", "TIMED", ""),
                match(4, "2026-12-02T15:00:00Z", "POSTPONED", "")));

        List<Match> found = source.fetchMatches(LocalDate.of(2026, 12, 2), List.of("PL"));

        assertEquals(List.of("fd-1", "fd-2"), found.stream().map(m -> m.matchId).toList());
        assertEquals("Home", found.get(0).homeTeam);
        assertEquals("Away FC", found.get(0).awayTeam, "full name when there is no short one");
        assertEquals(Instant.parse("2026-12-01T23:30:00Z").toEpochMilli(), found.get(0).kickoffMillis);
        assertEquals("test-key", keys.get(0));
    }

    @Test
    void countsOnlyTheNinetyMinutes() throws Exception {
        bodies.put("/v4/competitions/CL/matches", matches(
                match(1, "2026-12-02T20:00:00Z", "FINISHED",
                        "\"duration\":\"REGULAR\",\"fullTime\":{\"home\":2,\"away\":1}"),
                match(2, "2026-12-02T20:00:00Z", "FINISHED",
                        "\"duration\":\"PENALTY_SHOOTOUT\",\"fullTime\":{\"home\":7,\"away\":6},"
                                + "\"regularTime\":{\"home\":1,\"away\":1}"),
                match(3, "2026-12-02T20:00:00Z", "IN_PLAY", "\"fullTime\":{\"home\":1,\"away\":0}")));
        // Match 4 moved to another date, so only the single-match address knows it.
        bodies.put("/v4/matches/4", match(4, "2027-01-20T20:00:00Z", "POSTPONED", ""));

        List<MatchResult> results = source.fetchResults(List.of(stored(1), stored(2), stored(3), stored(4)));

        assertEquals(List.of("fd-1", "fd-2", "fd-4"), results.stream().map(r -> r.matchId).toList());
        assertEquals(2, results.get(0).homeGoals);
        assertEquals(1, results.get(1).homeGoals);
        assertEquals(1, results.get(1).awayGoals);
        assertTrue(results.get(2).voided);
    }

    @Test
    void voidsMatchesLeftOverFromMockData() throws Exception {
        Match mock = stored(1);
        mock.matchId = "0b6f1c2e-mock";

        assertTrue(source.fetchResults(List.of(mock)).get(0).voided);
        assertTrue(keys.isEmpty(), "the API is not asked about it");
    }

    @Test
    void reportsARefusedRequest() {
        IOException error = assertThrows(IOException.class,
                () -> source.fetchMatches(LocalDate.of(2026, 12, 2), List.of("SA")));
        assertTrue(error.getMessage().contains("403"));
    }

    private static Match stored(int id) {
        Match match = new Match();
        match.matchId = "fd-" + id;
        match.competition = "CL";
        match.kickoffMillis = Instant.parse("2026-12-02T20:00:00Z").toEpochMilli();
        return match;
    }

    private static String match(int id, String utc, String status, String score) {
        return "{\"id\":" + id + ",\"utcDate\":\"" + utc + "\",\"status\":\"" + status + "\","
                + "\"homeTeam\":{\"name\":\"Home FC\",\"shortName\":\"Home\"},"
                + "\"awayTeam\":{\"name\":\"Away FC\"},\"score\":{" + score + "}}";
    }

    private static String matches(String... items) {
        return "{\"matches\":[" + String.join(",", items) + "]}";
    }
}
