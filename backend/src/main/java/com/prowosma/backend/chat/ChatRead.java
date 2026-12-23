package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** How far a person has read in a channel. The id is person:channel. */
@Data
@Document("chat_reads")
public class ChatRead {
    @Id private String id;
    private String organizationId;
    private String email;
    private String channelId;
    private Instant readAt;
}
