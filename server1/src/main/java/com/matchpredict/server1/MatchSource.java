package com.matchpredict.server1;

import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** Where match data comes from. */
public interface MatchSource {
    /** The matches of these competitions that kick off on this date in Europe/Skopje. */
    List<Match> fetchMatches(LocalDate date, Collection<String> competitions) throws Exception;

    /**
     * Results for the matches that are settled: finished, or voided because they were postponed
     * or cancelled. A match that is not settled yet is left out.
     */
    List<MatchResult> fetchResults(List<Match> matches) throws Exception;
}
