package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class CreateLeagueRequest {
    public String name;
    public List<String> competitions = new ArrayList<>();

    public CreateLeagueRequest() {
    }

    public CreateLeagueRequest(String name, List<String> competitions) {
        this.name = name;
        this.competitions = competitions;
    }
}
