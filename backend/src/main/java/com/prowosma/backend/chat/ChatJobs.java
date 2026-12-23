package com.prowosma.backend.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ChatJobs {
    private static final Logger log = LoggerFactory.getLogger(ChatJobs.class);
    private final ChatService chat;
    private final MongoTemplate mongo;
    public ChatJobs(ChatService chat, MongoTemplate mongo) { this.chat = chat; this.mongo = mongo; }

    @Scheduled(fixedDelay = 30000, initialDelay = 60000)
    public void sendScheduled() {
        try { int n = chat.sendDue(); if (n > 0) log.info("scheduled chat: {} message(s) sent", n); }
        catch (RuntimeException e) { log.warn("scheduled chat run failed: {}", e.getClass().getSimpleName()); }
    }

    private static Index on(String... fields) { Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC); return i; }

    @EventListener(ContextRefreshedEvent.class)
    public void indexes() {
        try {
            mongo.indexOps("chat_pins").ensureIndex(on("organizationId", "channelId"));
            mongo.indexOps("chat_saved").ensureIndex(on("organizationId", "email"));
            mongo.indexOps("chat_reads").ensureIndex(on("organizationId", "email"));
            mongo.indexOps("chat_scheduled").ensureIndex(on("status", "sendAt"));
            mongo.indexOps("chat_votes").ensureIndex(on("organizationId", "pollId"));
            mongo.indexOps("chat_polls").ensureIndex(on("organizationId", "channelId"));
            mongo.indexOps("chat_status").ensureIndex(on("organizationId"));
        } catch (RuntimeException e) { log.warn("chat indexes could not be created: {}", e.getClass().getSimpleName()); }
    }
}
