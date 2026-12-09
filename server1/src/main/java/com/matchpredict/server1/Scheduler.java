package com.matchpredict.server1;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Decides what is due. Called often; it looks at the clock and at what the database says has
 * already happened, so jobs missed while the server was off are caught up.
 *
 * <ul>
 *   <li>08:00: fetch today's matches.</li>
 *   <li>01:00 the next day: fetch the results, retrying every 30 minutes until 06:00, then send
 *       what there is and void the rest.</li>
 * </ul>
 */
final class Scheduler {
    static final LocalTime MATCHES_AT = LocalTime.of(8, 0);
    static final LocalTime RESULTS_AT = LocalTime.of(1, 0);
    static final LocalTime RESULTS_DEADLINE = LocalTime.of(6, 0);
    static final Duration RESULTS_RETRY = Duration.ofMinutes(30);
    static final Duration MATCHES_RETRY = Duration.ofMinutes(5);

    private static final Logger LOG = Logger.getLogger(Scheduler.class.getName());

    private final Server1 server;
    private final Database database;
    private final Clock clock;
    private ZonedDateTime nextMatches;
    private ZonedDateTime nextResults;

    Scheduler(Server1 server, Database database, Clock clock) {
        this.server = server;
        this.database = database;
        this.clock = clock;
    }

    synchronized void tick() {
        try {
            ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), Server1.ZONE);
            if (closeOldDays(now)) {
                fetchToday(now);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Scheduled work failed", e);
        }
    }

    /** True once no earlier day is still waiting for its results. */
    private boolean closeOldDays(ZonedDateTime now) throws Exception {
        MatchDay day;
        while ((day = database.openDay()) != null && day.date().isBefore(now.toLocalDate())) {
            LocalDate next = day.date().plusDays(1);
            ZonedDateTime due = next.atTime(RESULTS_AT).atZone(Server1.ZONE);
            ZonedDateTime deadline = next.atTime(RESULTS_DEADLINE).atZone(Server1.ZONE);
            if (now.isBefore(due) || nextResults != null && now.isBefore(nextResults)) {
                return false;
            }
            boolean last = !now.isBefore(deadline);
            boolean sent;
            try {
                sent = server.sendResults(day, last);
            } catch (Exception e) {
                LOG.warning("Could not fetch the results of " + day.date() + ": " + e.getMessage());
                database.jobFailed(day.date(), Database.RESULTS_JOB);
                sent = false;
            }
            if (!sent) {
                ZonedDateTime retry = now.plus(RESULTS_RETRY);
                nextResults = !last && retry.isAfter(deadline) ? deadline : retry;
                return false;
            }
            nextResults = null;
        }
        return true;
    }

    private void fetchToday(ZonedDateTime now) throws Exception {
        LocalDate today = now.toLocalDate();
        if (now.toLocalTime().isBefore(MATCHES_AT) || nextMatches != null && now.isBefore(nextMatches)
                || database.jobDone(today, Database.MATCHES_JOB)) {
            return;
        }
        try {
            server.fetchScheduledDay(today);
            nextMatches = null;
        } catch (Exception e) {
            LOG.warning("Could not fetch the matches of " + today + ": " + e.getMessage());
            database.jobFailed(today, Database.MATCHES_JOB);
            nextMatches = now.plus(MATCHES_RETRY);
        }
    }
}
