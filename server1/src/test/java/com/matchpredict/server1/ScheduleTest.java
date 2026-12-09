package com.matchpredict.server1;

import com.matchpredict.common.dto.LeagueRegistration;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.dto.ResultsPacket;
import com.matchpredict.common.protocol.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The daily jobs against a real database, with a clock the test sets. */
class ScheduleTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:17-alpine");

    private static final class TestClock extends Clock {
        volatile Instant now;

        void skopje(String local) {
            now = LocalDateTime.parse(local).atZone(Server1.ZONE).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Two matches a day; the test decides how many have finished. */
    private static final class FakeSource implements MatchSource {
        final List<String> calls = new ArrayList<>();
        int finished;
        boolean broken;

        @Override
        public List<Match> fetchMatches(LocalDate date, Collection<String> competitions) throws IOException {
            calls.add("matches " + date + " " + competitions);
            if (broken) {
                throw new IOException("API down");
            }
            List<Match> matches = new ArrayList<>();
            for (String competition : competitions) {
                for (int i = 0; i < 2; i++) {
                    Match match = new Match();
                    match.matchId = date + competition + i;
                    match.competition = competition;
                    match.homeTeam = "home";
                    match.awayTeam = "away";
                    matches.add(match);
                }
            }
            return matches;
        }

        @Override
        public List<MatchResult> fetchResults(List<Match> matches) throws IOException {
            calls.add("results");
            if (broken) {
                throw new IOException("API down");
            }
            return matches.stream().limit(finished).map(m -> MatchResult.finished(m.matchId, 1, 0)).toList();
        }
    }

    private final TestClock clock = new TestClock();
    private final FakeSource source = new FakeSource();
    private Server1 server;

    @BeforeAll
    static void startDatabase() {
        DB.start();
    }

    @AfterAll
    static void stopDatabase() {
        DB.stop();
    }

    @BeforeEach
    void start() throws Exception {
        sql("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
        clock.skopje("2026-12-01T07:59:00");
        server = open();
        new LeagueRepository(dataSource()).save(new LeagueRegistration(1, "One", List.of("PL")));
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    @Test
    void fetchesAtEightOnceEvenAcrossRestarts() throws Exception {
        server.runDueJobs();
        assertTrue(source.calls.isEmpty());
        clock.skopje("2026-12-01T08:00:00");
        server.runDueJobs();
        server.close();
        server = open();
        server.runDueJobs();
        assertEquals(List.of("matches 2026-12-01 [PL]"), source.calls);
        assertEquals(1, server.undeliveredPackets(), "queued packets survive a restart");
        assertEquals(2, server.openMatches().size());
    }

    @Test
    void waitsForUnfinishedMatchesUntilSixThenVoidsThem() throws Exception {
        clock.skopje("2026-12-01T08:00:00");
        server.runDueJobs();
        source.finished = 1;
        source.calls.clear();

        clock.skopje("2026-12-02T00:59:00");
        server.runDueJobs();
        assertTrue(source.calls.isEmpty());
        clock.skopje("2026-12-02T01:00:00");
        server.runDueJobs();
        clock.skopje("2026-12-02T01:29:00");
        server.runDueJobs();
        assertEquals(1, source.calls.size(), "retries only every 30 minutes");
        clock.skopje("2026-12-02T01:30:00");
        server.runDueJobs();
        assertEquals(2, source.calls.size());

        clock.skopje("2026-12-02T06:00:00");
        server.runDueJobs();
        assertTrue(server.openMatches().isEmpty());
        ResultsPacket results = lastResults();
        assertEquals(List.of(false, true), results.results.stream().map(r -> r.voided).toList());
    }

    @Test
    void catchesUpAfterBeingOffAtOneAndAtEight() throws Exception {
        clock.skopje("2026-12-01T08:00:00");
        server.runDueJobs();
        server.close();
        source.finished = 2;
        source.calls.clear();

        clock.skopje("2026-12-02T11:00:00");
        server = open();
        server.runDueJobs();

        assertEquals(List.of("results", "matches 2026-12-02 [PL]"), source.calls);
        assertEquals(3, server.undeliveredPackets());
    }

    @Test
    void retriesWhenTheApiIsDown() throws Exception {
        source.broken = true;
        clock.skopje("2026-12-01T08:00:00");
        server.runDueJobs();
        source.broken = false;
        clock.skopje("2026-12-01T08:04:00");
        server.runDueJobs();
        assertEquals(1, source.calls.size());
        clock.skopje("2026-12-01T08:05:00");
        server.runDueJobs();
        assertEquals(2, server.openMatches().size());
    }

    private Server1 open() throws IOException {
        // Not started: nothing connects, so packets stay in the outbox to be inspected.
        return new Server1(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword(), "127.0.0.1", 0,
                "test-secret", source, clock);
    }

    private static javax.sql.DataSource dataSource() {
        org.postgresql.ds.PGSimpleDataSource dataSource = new org.postgresql.ds.PGSimpleDataSource();
        dataSource.setUrl(DB.getJdbcUrl());
        dataSource.setUser(DB.getUsername());
        dataSource.setPassword(DB.getPassword());
        return dataSource;
    }

    private static ResultsPacket lastResults() throws Exception {
        try (var connection = dataSource().getConnection();
             var statement = connection.createStatement();
             var rows = statement.executeQuery(
                     "SELECT payload FROM outbox WHERE type = 'RESULTS' ORDER BY id DESC LIMIT 1")) {
            rows.next();
            return Json.MAPPER.readValue(rows.getString(1), ResultsPacket.class);
        }
    }

    private static void sql(String text) throws SQLException {
        try (var connection = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
             var statement = connection.createStatement()) {
            statement.execute(text);
        }
    }
}
