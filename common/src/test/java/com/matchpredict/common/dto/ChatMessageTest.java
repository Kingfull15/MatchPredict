package com.matchpredict.common.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.matchpredict.common.protocol.Json;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatMessageTest {
    @Test
    void roundTripsThroughJson() throws Exception {
        ChatMessage original = new ChatMessage("id-1", 7, "ana", 9, "hello", 1234L);
        ChatMessage copy = Json.MAPPER.readValue(Json.write(original), ChatMessage.class);

        assertEquals("id-1", copy.getId());
        assertEquals(7, copy.getFromUserId());
        assertEquals("ana", copy.getFromName());
        assertEquals(9, copy.getToUserId());
        assertEquals("hello", copy.getText());
        assertEquals(1234L, copy.getSentAtMillis());
    }

    @Test
    void keepsTheWireFormat() {
        assertEquals("{\"id\":\"a\",\"fromUserId\":1,\"fromName\":\"n\",\"toUserId\":0,"
                        + "\"text\":\"t\",\"sentAtMillis\":5}",
                Json.write(new ChatMessage("a", 1, "n", 0, "t", 5)));
    }

    @Test
    void hasOnlyPrivateFinalFields() {
        assertTrue(Modifier.isFinal(ChatMessage.class.getModifiers()));
        for (var field : ChatMessage.class.getDeclaredFields()) {
            assertTrue(Modifier.isPrivate(field.getModifiers()) && Modifier.isFinal(field.getModifiers()),
                    field.getName());
        }
    }

    @Test
    void listCannotBeChangedNorAffectedByItsSource() {
        List<ChatMessage> source = new ArrayList<>(List.of(new ChatMessage("a", 1, "n", 0, "t", 5)));
        ChatMessageList list = new ChatMessageList(source);
        source.clear();

        assertEquals(1, list.getMessages().size());
        assertThrows(UnsupportedOperationException.class, () -> list.getMessages().clear());
    }
}
