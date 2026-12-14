package com.matchpredict.server1.football;

import com.fasterxml.jackson.databind.JsonNode;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.protocol.Competition;
import com.matchpredict.common.protocol.Json;
import com.matchpredict.server1.MatchSource;
import com.matchpredict.server1.Server1;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Matches and results from the football-data.org v4 API, within its rate limit. */
public final class FootballDataMatchSource implements MatchSource {
    private static final URI API = URI.create("https://api.football-data.org/v4/");
    private static final String ID_PREFIX = "fd-";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final long MAX_WAIT_SECONDS = 65;

    private final String apiKey;
    private final URI base;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private Instant blockedUntil = Instant.MIN;

    public FootballDataMatchSource(String apiKey, Clock clock) {
        this(apiKey, clock, API);
    }

    FootballDataMatchSource(String apiKey, Clock clock, URI base) {
        this.apiKey = apiKey;
        this.clock = clock;
        this.base = base;
    }

    @Override
    public List<Match> fetchMatches(LocalDate date, Collection<String> competitions) throws Exception {
        List<Match> matches = new ArrayList<>();
        Exception failure = null;
        int succeeded = 0;
        for (String competition : competitions) {
            JsonNode days;
            try {
                // The API filters by UTC date, so ask for the neighbouring days too.
                days = competitionMatches(competition, date.minusDays(1), date.plusDays(1));
            } catch (IOException e) {
                // One competition the plan does not include must not block the others.
                System.err.println("Skipping " + competition + ": " + e.getMessage());
                failure = e;
                continue;
            }
            succeeded++;
            for (JsonNode node : days) {
                String status = node.path("status").asText();
                Instant kickoff = Instant.parse(node.path("utcDate").asText());
                if (!LocalDate.ofInstant(kickoff, Server1.ZONE).equals(date)
                        || status.equals("CANCELLED") || status.equals("POSTPONED")) {
                    continue;
                }
                Match match = new Match();
                match.matchId = ID_PREFIX + node.path("id").asLong();
                match.competition = competition;
                match.homeTeam = teamName(node.path("homeTeam"));
                match.awayTeam = teamName(node.path("awayTeam"));
                match.kickoffMillis = kickoff.toEpochMilli();
                matches.add(match);
            }
        }
        if (succeeded == 0 && failure != null) {
            throw failure;
        }
        return matches;
    }

    @Override
    public List<MatchResult> fetchResults(List<Match> matches) throws Exception {
        Map<String, JsonNode> found = new HashMap<>();
        Set<String> competitions = new LinkedHashSet<>();
        LocalDate first = LocalDate.MAX;
        LocalDate last = LocalDate.MIN;
        for (Match match : matches) {
            if (!match.matchId.startsWith(ID_PREFIX)) {
                continue;
            }
            competitions.add(match.competition);
            LocalDate day = LocalDate.ofInstant(Instant.ofEpochMilli(match.kickoffMillis), ZoneOffset.UTC);
            first = day.isBefore(first) ? day : first;
            last = day.isAfter(last) ? day : last;
        }
        for (String competition : competitions) {
            for (JsonNode node : competitionMatches(competition, first, last)) {
                found.put(ID_PREFIX + node.path("id").asLong(), node);
            }
        }
        List<MatchResult> results = new ArrayList<>();
        for (Match match : matches) {
            if (!match.matchId.startsWith(ID_PREFIX)) {
                // A mock day left open when switching to real data has no real result.
                results.add(MatchResult.voided(match.matchId));
                continue;
            }
            JsonNode node = found.get(match.matchId);
            if (node == null) {
                // Moved to another date, so it is not in the list any more.
                node = get("matches/" + match.matchId.substring(ID_PREFIX.length()));
            }
            MatchResult result = result(match.matchId, node);
            if (result != null) {
                results.add(result);
            }
        }
        return results;
    }

    /** The 90-minute result, voided, or null while the match is not settled. */
    static MatchResult result(String matchId, JsonNode match) {
        switch (match.path("status").asText()) {
            case "POSTPONED", "CANCELLED", "SUSPENDED":
                return MatchResult.voided(matchId);
            case "FINISHED", "AWARDED": {
                JsonNode score = match.path("score");
                // After extra time or penalties, fullTime is no longer the 90-minute score.
                boolean regular = score.path("duration").asText("REGULAR").equals("REGULAR");
                JsonNode goals = score.path(regular ? "fullTime" : "regularTime");
                JsonNode home = goals.path("home");
                JsonNode away = goals.path("away");
                return home.isInt() && away.isInt()
                        ? MatchResult.finished(matchId, home.asInt(), away.asInt())
                        : null;
            }
            default:
                return null;
        }
    }

    /** Reports whether the key can read each of the each supported competition. */
    public boolean check(PrintStream out) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), Server1.ZONE);
        boolean all = true;
        for (String competition : Competition.ALL) {
            try {
                int count = competitionMatches(competition, today, today.plusDays(7)).size();
                out.println(competition + ": OK, " + count + " match(es) in the next 7 days");
            } catch (Exception e) {
                out.println(competition + ": FAILED, " + e.getMessage());
                all = false;
            }
        }
        return all;
    }

    private JsonNode competitionMatches(String competition, LocalDate from, LocalDate to) throws Exception {
        return get("competitions/" + competition + "/matches?dateFrom=" + from + "&dateTo=" + to)
                .path("matches");
    }

    private static String teamName(JsonNode team) {
        String name = team.path("shortName").asText("");
        if (name.isEmpty() || name.equals("null")) {
            name = team.path("name").asText("");
        }
        return name.isEmpty() || name.equals("null") ? "?" : name;
    }

    private synchronized JsonNode get(String path) throws IOException, InterruptedException {
        long wait = Duration.between(clock.instant(), blockedUntil.equals(Instant.MIN)
                ? clock.instant() : blockedUntil).toMillis();
        if (wait > 0) {
            Thread.sleep(Math.min(wait, MAX_WAIT_SECONDS * 1000));
            blockedUntil = Instant.MIN;
        }
        HttpRequest request = HttpRequest.newBuilder(base.resolve(path))
                .timeout(TIMEOUT)
                .header("X-Auth-Token", apiKey)
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        long reset = response.headers().firstValueAsLong("X-RequestCounter-Reset").orElse(60);
        boolean limited = response.statusCode() == 429;
        if (limited || response.headers().firstValueAsLong("X-RequestsAvailable").orElse(1) <= 0) {
            blockedUntil = clock.instant().plusSeconds(Math.min(reset, MAX_WAIT_SECONDS));
        }
        if (response.statusCode() != 200) {
            throw new IOException("football-data.org answered " + response.statusCode() + " for " + path
                    + (response.statusCode() == 403 ? " (not included in this API plan, or a bad key)" : ""));
        }
        return Json.MAPPER.readTree(response.body());
    }
}
