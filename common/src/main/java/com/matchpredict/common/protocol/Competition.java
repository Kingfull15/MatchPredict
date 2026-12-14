package com.matchpredict.common.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The football competitions a league can follow (football-data.org codes). */
public final class Competition {
    public static final String CHAMPIONS_LEAGUE = "CL";
    public static final String PREMIER_LEAGUE = "PL";
    public static final String SERIE_A = "SA";
    public static final String LA_LIGA = "PD";
    public static final String BUNDESLIGA = "BL1";
    public static final String EUROPA_LEAGUE = "EL";
    public static final String CONFERENCE_LEAGUE = "UECL";

    public static final List<String> ALL = Collections.unmodifiableList(
            Arrays.asList(CHAMPIONS_LEAGUE, EUROPA_LEAGUE, CONFERENCE_LEAGUE, PREMIER_LEAGUE,
                    LA_LIGA, BUNDESLIGA, SERIE_A));

    private Competition() {
    }
}
