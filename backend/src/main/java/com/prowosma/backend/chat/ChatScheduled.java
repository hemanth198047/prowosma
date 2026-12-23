package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document("chat_scheduled")
public class ChatScheduled {
    @Id private String id;
    private String organizationId;
    private String channelId;
    private String authorEmail;
    private String authorName;
    private String content;
    private Instant sendAt;
    /** PENDING, SENDING, SENT, CANCELLED or FAILED. */
    private String status = "PENDING";
    private String failure;
    private Instant createdAt;
}
