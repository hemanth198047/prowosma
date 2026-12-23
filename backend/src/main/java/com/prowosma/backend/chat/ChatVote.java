package com.prowosma.backend.chat;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One person's vote in one poll. The id is poll:person, so voting again replaces the earlier vote. */
@Data
@Document("chat_votes")
public class ChatVote {
    @Id private String id;
    private String organizationId;
    private String pollId;
    private String email;
    private List<String> optionIds = new ArrayList<>();
    private Instant at;
}
