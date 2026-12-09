package com.matchpredict.app.ui;

import com.matchpredict.app.R;
import com.matchpredict.common.protocol.Achievement;

/** The name and condition of each achievement, from strings.xml. */
final class AchievementTexts {
    private AchievementTexts() {
    }

    static int title(String code) {
        switch (code) {
            case Achievement.FIRST_STEPS: return R.string.achievement_first_steps;
            case Achievement.BULLSEYE: return R.string.achievement_bullseye;
            case Achievement.SHARPSHOOTER: return R.string.achievement_sharpshooter;
            case Achievement.ORACLE: return R.string.achievement_oracle;
            case Achievement.HAT_TRICK: return R.string.achievement_hat_trick;
            case Achievement.PERFECT_DAY: return R.string.achievement_perfect_day;
            case Achievement.ON_FIRE: return R.string.achievement_on_fire;
            case Achievement.UNSTOPPABLE: return R.string.achievement_unstoppable;
            case Achievement.REGULAR: return R.string.achievement_regular;
            case Achievement.VETERAN: return R.string.achievement_veteran;
            case Achievement.CENTURY: return R.string.achievement_century;
            case Achievement.DAY_WINNER: return R.string.achievement_day_winner;
            case Achievement.CLIMBER: return R.string.achievement_climber;
            case Achievement.TOP_OF_THE_TABLE: return R.string.achievement_top_of_the_table;
            default: return R.string.achievement_unknown;
        }
    }

    static int description(String code) {
        switch (code) {
            case Achievement.FIRST_STEPS: return R.string.condition_first_steps;
            case Achievement.BULLSEYE: return R.string.condition_bullseye;
            case Achievement.SHARPSHOOTER: return R.string.condition_sharpshooter;
            case Achievement.ORACLE: return R.string.condition_oracle;
            case Achievement.HAT_TRICK: return R.string.condition_hat_trick;
            case Achievement.PERFECT_DAY: return R.string.condition_perfect_day;
            case Achievement.ON_FIRE: return R.string.condition_on_fire;
            case Achievement.UNSTOPPABLE: return R.string.condition_unstoppable;
            case Achievement.REGULAR: return R.string.condition_regular;
            case Achievement.VETERAN: return R.string.condition_veteran;
            case Achievement.CENTURY: return R.string.condition_century;
            case Achievement.DAY_WINNER: return R.string.condition_day_winner;
            case Achievement.CLIMBER: return R.string.condition_climber;
            case Achievement.TOP_OF_THE_TABLE: return R.string.condition_top_of_the_table;
            default: return R.string.achievement_unknown;
        }
    }
}
