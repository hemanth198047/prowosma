package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Document("chat_polls")
public class ChatPoll {
    @Id private String id;
    private String organizationId;
    private String channelId;
    private String messageId;
    private String question;
    private List<Option> options = new ArrayList<>();
    private boolean multiple;
    /** When true, results show counts but never who voted. */
    private boolean anonymous = true;
    private Instant closesAt;
    private boolean closed;
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Option { private String id; private String text; }
}
