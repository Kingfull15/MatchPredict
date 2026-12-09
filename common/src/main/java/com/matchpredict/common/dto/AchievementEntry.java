package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class AchievementEntry {
    /** A constant from {@link com.matchpredict.common.protocol.Achievement}. */
    public String code;
    public List<AchievementHolder> holders = new ArrayList<>();
}
