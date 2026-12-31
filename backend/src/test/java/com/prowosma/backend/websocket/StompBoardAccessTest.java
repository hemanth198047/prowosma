package com.prowosma.backend.websocket;

import com.prowosma.backend.config.StompAccessPolicy;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Who may listen to and send on a live whiteboard. Pure Java, no Spring. */
class StompBoardAccessTest {
    private final Map<String, String> boards = Map.of("b1", "ws1", "b2", "ws2");
    private final Set<String> members = Set.of("ann@x.com|ws1", "bob@x.com|ws2");

    private StompAccessPolicy policy() {
        return new StompAccessPolicy(new StompAccessPolicy.Directory() {
            @Override public Optional<String> workspaceOfDoc(String docId) { return Optional.empty(); }
            @Override public Optional<String> workspaceOfBoard(String boardId) { return Optional.ofNullable(boards.get(boardId)); }
            @Override public boolean isMember(String email, String workspaceId) { return members.contains(email + "|" + workspaceId); }
        });
    }

    @Test void onlyMembersOfTheBoardsWorkspaceMayListenOrSend() {
        StompAccessPolicy p = policy();
        assertTrue(p.canSubscribe("ann@x.com", "/topic/board/b1"));
        assertTrue(p.canSend("ann@x.com", "/app/board/b1/cursor"));
        assertTrue(p.canSend("ann@x.com", "/app/board/b1/presence"));
        assertFalse(p.canSubscribe("bob@x.com", "/topic/board/b1"), "a member of another workspace");
        assertFalse(p.canSend("bob@x.com", "/app/board/b1/cursor"));
        assertFalse(p.canSubscribe("stranger@x.com", "/topic/board/b1"));
        assertFalse(p.canSubscribe(null, "/topic/board/b1"));
    }

    @Test void aBoardThatDoesNotExistWildcardsAndOtherDestinationsAreRefused() {
        StompAccessPolicy p = policy();
        assertFalse(p.canSubscribe("ann@x.com", "/topic/board/nope"));
        assertFalse(p.canSubscribe("ann@x.com", "/topic/board/*"));
        assertFalse(p.canSubscribe("ann@x.com", "/topic/board/**"));
        assertFalse(p.canSubscribe("ann@x.com", "/topic/board/b1/extra"));
        assertFalse(p.canSend("ann@x.com", "/app/board/b1/edit"), "board contents are never written over the socket");
        assertFalse(p.canSend("ann@x.com", "/app/board/*/cursor"));
    }
}
