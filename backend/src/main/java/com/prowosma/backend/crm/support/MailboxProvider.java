package com.prowosma.backend.crm.support;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Reads a support mailbox. The intake never cares which provider supplied the mail: a provider turns the messages it finds into the same plain map the web
 * hook accepts. Adding Gmail API or Microsoft Graph later means adding one class that implements this and choosing it in the settings; nothing else changes.
 */
public interface MailboxProvider {
    /** The value stored in the settings (IMAP, ...). */
    String id();

    /** A connection settings snapshot with the password in clear for this call only. */
    record Conn(String host, int port, String security, String username, String password, String folder) {}

    /** One message read from the mailbox. {@code mail} is in the intake's format; {@code done} marks it handled at the provider (for IMAP: seen). */
    interface Item { Map<String, Object> mail(); void done() throws IOException; String problem(); }

    /** Open batch of unhandled messages; closing it releases the connection. */
    interface Batch extends Closeable { List<Item> items(); int waiting(); }

    /** Connects and returns up to {@code max} unhandled messages. Throws IOException with a message safe to show (no password). */
    Batch fetch(Conn c, int max) throws IOException;

    /** Connects, opens the folder and reports how many messages are waiting, touching nothing. */
    int test(Conn c) throws IOException;
}
