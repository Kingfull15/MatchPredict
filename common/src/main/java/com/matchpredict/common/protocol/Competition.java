package com.matchpredict.common.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The football competitions a league can follow (football-data.org codes). */
public final class Competition {
    public static final String CHAMPIONS_LEAGUE = "CL";
    public static final String PREMIER_LEAGUE = "PL";
    public static final String SERIE_A = "SA";

    public static final List<String> ALL = Collections.unmodifiableList(
            Arrays.asList(CHAMPIONS_LEAGUE, PREMIER_LEAGUE, SERIE_A));

    private Competition() {
    }
}
