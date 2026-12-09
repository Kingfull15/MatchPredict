package com.matchpredict.league;

import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.dto.MatchesPacket;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.Prediction;
import com.matchpredict.common.dto.ResultsPacket;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.Achievement;
import com.matchpredict.common.protocol.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeagueStoreTest {
    private static final long FIRST_KICKOFF = 1_000_000;
    private static final int ANA = 1;
    private static final int BEN = 2;

    @TempDir
    Path dir;
    private LeagueStore store;

    @BeforeEach
    void open() throws SQLException {
        store = new LeagueStore(dir);
        store.saveMembers(List.of(new Member(ANA, "ana"), new Member(BEN, "ben")));
        store.applyMatches("m1", matches("day1",
                match("late", FIRST_KICKOFF + 5000), match("early", FIRST_KICKOFF)));
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void locksEveryMatchAtTheEarliestKickoff() throws Exception {
        save(ANA, FIRST_KICKOFF - 1, new Prediction("late", 1, 0));
        assertFalse(store.dayFor(ANA, FIRST_KICKOFF - 1).locked);
        assertTrue(store.dayFor(ANA, FIRST_KICKOFF).locked);

        ServiceException error = assertThrows(ServiceException.class,
                () -> save(ANA, FIRST_KICKOFF, new Prediction("late", 2, 0)));
        assertEquals(ErrorCode.LOCKED, error.code());
        assertEquals(1, store.dayFor(ANA, FIRST_KICKOFF).matches.get(1).mine.homeGoals);
    }

    @Test
    void hidesOtherPredictionsUntilTheLock() throws Exception {
        save(BEN, 0, new Prediction("early", 2, 2));
        assertTrue(store.dayFor(ANA, FIRST_KICKOFF - 1).matches.get(0).others.isEmpty());
        assertEquals("ben", store.dayFor(ANA, FIRST_KICKOFF).matches.get(0).others.get(0).username);
    }

    @Test
    void savesAllPredictionsOrNone() throws Exception {
        assertThrows(ServiceException.class,
                () -> save(ANA, 0, new Prediction("early", 1, 0), new Prediction("late", -1, 0)));
        assertNull(store.dayFor(ANA, 0).matches.get(0).mine);
        assertThrows(ServiceException.class, () -> save(ANA, 0, new Prediction("unknown", 1, 0)));
    }

    @Test
    void scoresOnceDeletesPredictionsAndSkipsVoidedMatches() throws Exception {
        save(ANA, 0, new Prediction("early", 2, 1), new Prediction("late", 3, 0));
        save(BEN, 0, new Prediction("early", 1, 0), new Prediction("late", 0, 0));
        ResultsPacket results = results("day1",
                MatchResult.finished("early", 2, 1), MatchResult.voided("late"));

        assertTrue(store.applyResults("r1", results));
        assertFalse(store.applyResults("r1", results), "same packet again");
        assertFalse(store.applyResults("r2", results), "day already scored");

        assertEquals(List.of(3, 1), store.leaderboard().stream().map(e -> e.points).toList());
        DayView day = store.dayFor(ANA, 0);
        assertTrue(day.scored && day.locked);
        assertNull(day.matches.get(0).mine);
        assertTrue(day.matches.get(1).result.voided);
    }

    @Test
    void aRepeatedMatchDayKeepsThePredictions() throws Exception {
        save(ANA, 0, new Prediction("early", 2, 1));
        assertFalse(store.applyMatches("m2", matches("day1", match("early", FIRST_KICKOFF))));
        assertEquals(2, store.dayFor(ANA, 0).matches.get(0).mine.homeGoals);
    }

    @Test
    void keepsDataAfterReopening() throws Exception {
        save(ANA, 0, new Prediction("early", 2, 1));
        store.close();
        store = new LeagueStore(dir);
        assertEquals(2, store.dayFor(ANA, 0).matches.get(0).mine.homeGoals);
        assertFalse(store.applyMatches("m1", matches("day2", match("other", 1))), "packet id remembered");
    }

    @Test
    void awardsAchievementsAndKeepsTheFirstDate() throws Exception {
        save(ANA, 0, new Prediction("early", 2, 1), new Prediction("late", 0, 0));
        assertEquals(List.of("ana"), holders(Achievement.FIRST_STEPS));
        assertTrue(holders(Achievement.BULLSEYE).isEmpty());

        store.applyResults("r1", results("day1",
                MatchResult.finished("early", 2, 1), MatchResult.finished("late", 1, 1)));

        assertEquals(List.of("ana"), holders(Achievement.BULLSEYE));
        assertTrue(holders(Achievement.DAY_WINNER).isEmpty(), "only one player predicted");
        assertEquals("2026-12-01", store.achievements().achievements.get(1).holders.get(0).date);
    }

    @Test
    void aRemovedMemberLosesEverything() throws Exception {
        save(BEN, 0, new Prediction("early", 2, 1));
        store.holdMessage(message("x", ANA, BEN));
        assertTrue(store.removeMember("gone", BEN));

        assertEquals(1, store.leaderboard().size());
        assertTrue(holders(Achievement.FIRST_STEPS).isEmpty());
        assertTrue(store.heldFor(BEN).isEmpty());
        assertEquals(ErrorCode.NOT_MEMBER, assertThrows(ServiceException.class,
                () -> save(BEN, 0, new Prediction("early", 2, 1))).code());
        assertThrows(ServiceException.class, () -> store.holdMessage(message("y", ANA, BEN)));
    }

    @Test
    void holdsPrivateMessagesUntilTheyAreDelivered() throws Exception {
        store.holdMessage(message("x", ANA, BEN));
        store.holdMessage(message("x", ANA, BEN));
        store.close();
        store = new LeagueStore(dir);
        assertEquals(1, store.heldFor(BEN).size(), "stored once, and survives a restart");

        store.delivered(ANA, List.of("x"));
        assertEquals(1, store.heldFor(BEN).size(), "only the recipient can confirm");
        store.delivered(BEN, List.of("x"));
        assertTrue(store.heldFor(BEN).isEmpty());
    }

    private List<String> holders(String code) throws SQLException {
        return store.achievements().achievements.stream().filter(a -> a.code.equals(code))
                .flatMap(a -> a.holders.stream()).map(h -> h.username).toList();
    }

    private static ChatMessage message(String id, int from, int to) {
        ChatMessage message = new ChatMessage();
        message.id = id;
        message.fromUserId = from;
        message.fromName = "sender";
        message.toUserId = to;
        message.text = "hi";
        return message;
    }

    private void save(int user, long now, Prediction... predictions) throws Exception {
        store.savePredictions(user, new SavePredictionsRequest("day1", List.of(predictions)), now);
    }

    private static Match match(String id, long kickoff) {
        Match match = new Match();
        match.matchId = id;
        match.competition = "PL";
        match.homeTeam = id + " home";
        match.awayTeam = id + " away";
        match.kickoffMillis = kickoff;
        return match;
    }

    private static MatchesPacket matches(String day, Match... matches) {
        MatchesPacket packet = new MatchesPacket();
        packet.matchDayId = day;
        packet.date = "2026-12-01";
        packet.matches = List.of(matches);
        return packet;
    }

    private static ResultsPacket results(String day, MatchResult... results) {
        ResultsPacket packet = new ResultsPacket();
        packet.matchDayId = day;
        packet.results = List.of(results);
        return packet;
    }
}
