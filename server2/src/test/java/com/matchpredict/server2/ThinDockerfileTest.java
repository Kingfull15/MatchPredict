package com.matchpredict.server2;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ThinDockerfileTest {
    @Test
    void onlySetsTheLeagueSettingsOnTopOfTheBaseImage() {
        LeagueLauncher.LeagueSpec league =
                new LeagueLauncher.LeagueSpec(42, "Friends UCL", List.of("CL", "PL"), 30100, "secret-token");
        assertEquals("""
                FROM registry.local/league-server-base:1.0
                ENV LEAGUE_ID=42
                ENV LEAGUE_NAME="Friends UCL"
                ENV FOOTBALL_LEAGUES="CL,PL"
                VOLUME /data
                CMD ["java", "-jar", "/app/league-server.jar"]
                """, ThinDockerfile.of("registry.local/league-server-base:1.0", league));
    }

    @Test
    void aLeagueNameCannotEscapeItsLine() {
        assertEquals("\"a\\\"b \\$HOME \\\\\"", ThinDockerfile.quote("a\"b $HOME \\"));
        assertThrows(IllegalArgumentException.class, () -> ThinDockerfile.quote("a\nRUN rm -rf /"));
    }
}
