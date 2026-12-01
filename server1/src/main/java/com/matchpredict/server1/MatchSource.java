package com.matchpredict.server1;

import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;

import java.time.LocalDate;
import java.util.List;

/** Where match data comes from. The football-data.org client will implement this later. */
public interface MatchSource {
    List<Match> fetchMatches(LocalDate date) throws Exception;

    List<MatchResult> fetchResults(List<Match> matches) throws Exception;
}
