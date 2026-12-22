package com.matchpredict.common.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ChatMessageList {
    private final List<ChatMessage> messages;

    @JsonCreator
    public ChatMessageList(@JsonProperty("messages") List<ChatMessage> messages) {
        this.messages = Collections.unmodifiableList(
                messages == null ? new ArrayList<>() : new ArrayList<>(messages));
    }

    public List<ChatMessage> getMessages() {
        return messages;
    }
}
