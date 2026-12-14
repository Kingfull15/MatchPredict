package com.matchpredict.server1.mock;

import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.protocol.Competition;
import com.matchpredict.server1.MatchSource;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Invented fixtures and random scores, so a whole match day can be played in minutes. */
public final class MockMatchSource implements MatchSource {
    private static final Map<String, List<String>> TEAMS = Map.of(
            Competition.CHAMPIONS_LEAGUE, List.of("Real Madrid", "Bayern Munich", "Paris Saint-Germain",
                    "Barcelona", "Borussia Dortmund", "Benfica"),
            Competition.PREMIER_LEAGUE, List.of("Arsenal", "Liverpool", "Manchester City", "Chelsea",
                    "Tottenham", "Newcastle"),
            Competition.SERIE_A, List.of("Inter", "Milan", "Juventus", "Napoli", "Roma", "Lazio"),
            Competition.LA_LIGA, List.of("Real Madrid", "Barcelona", "Atletico Madrid", "Sevilla",
                    "Valencia", "Villarreal"),
            Competition.BUNDESLIGA, List.of("Bayern Munich", "Borussia Dortmund", "Leverkusen", "Leipzig",
                    "Stuttgart", "Frankfurt"),
            Competition.EUROPA_LEAGUE, List.of("Roma", "Lyon", "Porto", "Aston Villa", "Ajax", "Lazio"),
            Competition.CONFERENCE_LEAGUE, List.of("Fiorentina", "Chelsea", "Betis", "Celtic", "Legia Warsaw",
                    "Club Brugge"));
    private static final int MATCHES_PER_COMPETITION = 2;

    private final Clock clock;
    private final Duration firstKickoffDelay;
    private final Random random = new Random();

    public MockMatchSource(Clock clock, Duration firstKickoffDelay) {
        this.clock = clock;
        this.firstKickoffDelay = firstKickoffDelay;
    }

    @Override
    public List<Match> fetchMatches(LocalDate date, Collection<String> competitions) {
        List<Match> matches = new ArrayList<>();
        long firstKickoff = clock.millis() + firstKickoffDelay.toMillis();
        for (String competition : Competition.ALL) {
            if (!competitions.contains(competition)) {
                continue;
            }
            List<String> teams = new ArrayList<>(TEAMS.get(competition));
            Collections.shuffle(teams, random);
            for (int i = 0; i < MATCHES_PER_COMPETITION; i++) {
                Match match = new Match();
                match.matchId = UUID.randomUUID().toString();
                match.competition = competition;
                match.homeTeam = teams.get(2 * i);
                match.awayTeam = teams.get(2 * i + 1);
                match.kickoffMillis = firstKickoff + Duration.ofMinutes(15L * i).toMillis();
                matches.add(match);
            }
        }
        return matches;
    }

    @Override
    public List<MatchResult> fetchResults(List<Match> matches) {
        List<Integer> goals = Arrays.asList(0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 3, 4);
        List<MatchResult> results = new ArrayList<>();
        for (Match match : matches) {
            results.add(MatchResult.finished(match.matchId,
                    goals.get(random.nextInt(goals.size())), goals.get(random.nextInt(goals.size()))));
        }
        return results;
    }
}
