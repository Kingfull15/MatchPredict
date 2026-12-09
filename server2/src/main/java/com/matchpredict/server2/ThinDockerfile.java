package com.matchpredict.server2;

/** The per-league Dockerfile: the shared base image plus this league's settings. */
final class ThinDockerfile {
    private ThinDockerfile() {
    }

    static String of(String baseImage, LeagueLauncher.LeagueSpec league) {
        return "FROM " + baseImage + "\n"
                + "ENV LEAGUE_ID=" + league.id() + "\n"
                + "ENV LEAGUE_NAME=" + quote(league.name()) + "\n"
                + "ENV FOOTBALL_LEAGUES=" + quote(String.join(",", league.competitions())) + "\n"
                + "VOLUME /data\n"
                + "CMD [\"java\", \"-jar\", \"/app/league-server.jar\"]\n";
    }

    /** The league name is user input, so nothing in it may end the value or expand a variable. */
    static String quote(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            if (Character.isISOControl(c)) {
                throw new IllegalArgumentException("Control character in a league setting");
            }
            if (c == '\\' || c == '"' || c == '$') {
                quoted.append('\\');
            }
            quoted.append(c);
        }
        return quoted.append('"').toString();
    }
}
