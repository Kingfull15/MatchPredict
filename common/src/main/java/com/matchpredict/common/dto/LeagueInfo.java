package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class LeagueInfo {
    public int id;
    public String name;
    public boolean admin;
    /** Only filled in for the admin. */
    public String joinCode;
    public List<String> competitions = new ArrayList<>();
    /** Address of the server dedicated to this league. */
    public String host;
    public int port;
}
