package com.matchpredict.common.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

/** The JSON body of every frame. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Envelope {
    public String type;
    /** Set on requests that expect an answer, and copied onto the answer. */
    public String requestId;
    /** Set on server-to-server packets that must be acknowledged. */
    public String packetId;
    public JsonNode payload;

    public Envelope() {
    }

    public Envelope(String type, String requestId, String packetId, JsonNode payload) {
        this.type = type;
        this.requestId = requestId;
        this.packetId = packetId;
        this.payload = payload;
    }
}
