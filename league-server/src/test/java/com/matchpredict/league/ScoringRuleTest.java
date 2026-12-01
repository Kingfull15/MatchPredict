package com.matchpredict.league;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScoringRuleTest {
    @ParameterizedTest(name = "predicted {0}:{1}, real {2}:{3} -> {4}")
    @CsvSource({
            // The four examples from the plan
            "3,1, 2,1, 1",
            "2,2, 1,1, 1",
            "1,1, 1,1, 3",
            "2,0, 0,1, 0",
            "0,2, 1,3, 1",
            "1,1, 2,1, 0",
            "2,1, 1,1, 0",
            "0,0, 0,0, 3",
    })
    void scores(int predictedHome, int predictedAway, int home, int away, int expected) {
        assertEquals(expected, ScoringRule.points(predictedHome, predictedAway, home, away));
    }
}
