package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class DayView {
    /** Null when the league has not received any matches yet. */
    public String matchDayId;
    public String date;
    public long lockAtMillis;
    /** The server clock, so the client countdown does not depend on the phone clock. */
    public long serverTimeMillis;
    public boolean locked;
    public boolean scored;
    public List<DayMatch> matches = new ArrayList<>();
}
