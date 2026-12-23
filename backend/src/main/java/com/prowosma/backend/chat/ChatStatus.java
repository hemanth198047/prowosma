package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** What a person chose to show others: AVAILABLE, BUSY, AWAY or DND, with a short text. Not live presence. The id is workspace:person. */
@Data
@Document("chat_status")
public class ChatStatus {
    @Id private String id;
    private String organizationId;
    private String email;
    private String state = "AVAILABLE";
    private String text;
    private Instant until;
}
