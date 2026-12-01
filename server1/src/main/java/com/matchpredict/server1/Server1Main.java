package com.matchpredict.server1;

import com.matchpredict.common.config.Env;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.server1.mock.MockMatchSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Server1Main {
    private static final Pattern SCORE = Pattern.compile("(\\d{1,2}):(\\d{1,2})");
    private static final String HELP = """
            Commands:
              matches                 publish today's mock matches (the 08:00 job)
              results                 publish random results (the 01:00 job)
              results 2:1 x 0:0 ...   publish these scores, in 'list' order; x = postponed
              list                    show the open match day
              quit""";

    private Server1Main() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        Clock clock = Clock.systemUTC();
        Server1 server = new Server1(
                Env.get("DB_URL", "jdbc:postgresql://127.0.0.1:5433/server1"),
                Env.get("DB_USER", "matchpredict"),
                Env.get("DB_PASSWORD", "matchpredict"),
                Env.get("BIND_ADDRESS", "127.0.0.1"),
                Env.getInt("SERVER1_PORT", 7001),
                new MockMatchSource(clock, Duration.ofMinutes(Env.getInt("KICKOFF_DELAY_MINUTES", 5))),
                clock);
        server.start();
        System.out.println("Server 1 listening on port " + server.port());
        System.out.println(HELP);

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            String[] words = line.trim().split("\\s+");
            try {
                switch (words[0]) {
                    case "" -> { }
                    case "matches" -> {
                        System.out.println(server.publishMatches());
                        list(server);
                    }
                    case "results" -> System.out.println(results(server, words));
                    case "list" -> list(server);
                    case "quit" -> {
                        server.close();
                        return;
                    }
                    default -> System.out.println(HELP);
                }
            } catch (Exception e) {
                System.out.println("Failed: " + e.getMessage());
            }
        }
        // No console (stdin closed): keep serving.
        Thread.currentThread().join();
    }

    private static String results(Server1 server, String[] words) throws Exception {
        if (words.length == 1) {
            return server.publishResults();
        }
        List<Match> matches = server.openMatches();
        if (words.length - 1 != matches.size()) {
            return "Give exactly " + matches.size() + " scores (see 'list').";
        }
        List<MatchResult> results = new ArrayList<>();
        for (int i = 0; i < matches.size(); i++) {
            String word = words[i + 1];
            Matcher score = SCORE.matcher(word);
            if (word.equalsIgnoreCase("x")) {
                results.add(MatchResult.voided(matches.get(i).matchId));
            } else if (score.matches()) {
                results.add(MatchResult.finished(matches.get(i).matchId,
                        Integer.parseInt(score.group(1)), Integer.parseInt(score.group(2))));
            } else {
                return "Not a score: " + word;
            }
        }
        return server.publishResults(results);
    }

    private static void list(Server1 server) {
        DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm").withZone(Server1.ZONE);
        List<Match> matches = server.openMatches();
        if (matches.isEmpty()) {
            System.out.println("No open match day.");
        }
        for (int i = 0; i < matches.size(); i++) {
            Match match = matches.get(i);
            System.out.printf("  %d. [%s] %s %s - %s%n", i + 1, match.competition,
                    time.format(Instant.ofEpochMilli(match.kickoffMillis)), match.homeTeam, match.awayTeam);
        }
    }
}
