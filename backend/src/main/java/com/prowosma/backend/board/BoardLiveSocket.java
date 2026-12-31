package com.prowosma.backend.board;

import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.Map;

/**
 * Socket entry points for live whiteboards. Who may send here is decided before these methods run, by StompAccessPolicy
 * (workspace members only, for a board that exists). The identity used is the authenticated connection's, not anything in the message.
 */
@Controller
public class BoardLiveSocket {
    private final BoardLive live;

    public BoardLiveSocket(BoardLive live) { this.live = live; }

    @MessageMapping("/board/{boardId}/cursor")
    public void cursor(@DestinationVariable String boardId, @Payload Map<String, Object> payload, Principal user) {
        live.cursor(user == null ? null : user.getName(), boardId, payload);
    }

    @MessageMapping("/board/{boardId}/presence")
    public void presence(@DestinationVariable String boardId, @Payload Map<String, Object> payload, Principal user) {
        live.presence(user == null ? null : user.getName(), boardId, payload);
    }
}
