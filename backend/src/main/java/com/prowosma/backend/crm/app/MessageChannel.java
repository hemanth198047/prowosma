package com.prowosma.backend.crm.app;

/**
 * One way of reaching a person. E-mail is live (it goes through the workspace's mail setup). SMS and WhatsApp have only a record-only adapter until a
 * provider account is connected: the message is logged as "recorded, not sent". Social posting has no adapter at all and is reported as not connected.
 */
public interface MessageChannel {
    String id();
    /** True only if this adapter really delivers to the outside world. */
    boolean live();
    /** True if the message was handed on (live) or recorded (record-only); false if it could not be. */
    boolean send(String to, String toName, String subject, String content);
    /** Whether this channel really delivers for one workspace (a channel can be connected per workspace). */
    default boolean live(String org) { return live(); }
    /** Same as {@link #send(String, String, String, String)} for one workspace. */
    default boolean send(String org, String to, String toName, String subject, String content) { return send(to, toName, subject, content); }
}
