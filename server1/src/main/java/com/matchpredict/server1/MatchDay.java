package com.matchpredict.server1;

import com.matchpredict.common.dto.Match;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** The fetched matches of one date, and the competitions that were asked for. */
record MatchDay(String id, LocalDate date, Set<String> competitions, List<Match> matches) {
}
