package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A pinned message. The id is channel:message, so a message can be pinned once. */
@Data
@Document("chat_pins")
public class ChatPin {
    @Id private String id;
    private String organizationId;
    private String channelId;
    private String messageId;
    private String pinnedBy;
    private Instant at;
}
