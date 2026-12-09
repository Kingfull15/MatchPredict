package com.matchpredict.common.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The achievement codes, in the order they are listed in the app. */
public final class Achievement {
    public static final String FIRST_STEPS = "FIRST_STEPS";
    public static final String BULLSEYE = "BULLSEYE";
    public static final String SHARPSHOOTER = "SHARPSHOOTER";
    public static final String ORACLE = "ORACLE";
    public static final String HAT_TRICK = "HAT_TRICK";
    public static final String PERFECT_DAY = "PERFECT_DAY";
    public static final String ON_FIRE = "ON_FIRE";
    public static final String UNSTOPPABLE = "UNSTOPPABLE";
    public static final String REGULAR = "REGULAR";
    public static final String VETERAN = "VETERAN";
    public static final String CENTURY = "CENTURY";
    public static final String DAY_WINNER = "DAY_WINNER";
    public static final String CLIMBER = "CLIMBER";
    public static final String TOP_OF_THE_TABLE = "TOP_OF_THE_TABLE";

    public static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(
            FIRST_STEPS, BULLSEYE, SHARPSHOOTER, ORACLE, HAT_TRICK, PERFECT_DAY, ON_FIRE, UNSTOPPABLE,
            REGULAR, VETERAN, CENTURY, DAY_WINNER, CLIMBER, TOP_OF_THE_TABLE));

    private Achievement() {
    }
}
