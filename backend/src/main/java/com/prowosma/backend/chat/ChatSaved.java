package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A message someone saved for later. Private to that person. The id is person:message. */
@Data
@Document("chat_saved")
public class ChatSaved {
    @Id private String id;
    private String organizationId;
    private String email;
    private String channelId;
    private String messageId;
    private String note;
    private Instant at;
}
