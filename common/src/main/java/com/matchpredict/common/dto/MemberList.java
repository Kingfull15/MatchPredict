package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class MemberList {
    /** Only filled in for clients asking about a league. */
    public int adminId;
    public List<Member> members = new ArrayList<>();
}
