/**
 * Live whiteboard connection: "the board changed" nudges, other people's cursors and who is here.
 * The socket carries no board content. A nudge makes the page ask the normal endpoint what changed. If the socket is down the page keeps polling.
 */
import { useEffect, useRef, useState, useCallback } from "react";
import { getToken } from "../api/client";

const BEAT_MS = 10000;

export function useBoardLive(boardId, enabled, { onChanged, onReconnect } = {}) {
  const [connected, setConnected] = useState(false);
  const [people, setPeople] = useState({}); // email -> { seen, x, y }
  const clientRef = useRef(null);
  const handlers = useRef({});
  handlers.current = { onChanged, onReconnect };
  const everConnected = useRef(false);
  const lastCursor = useRef(0);

  useEffect(() => {
    if (!boardId || !enabled) return undefined;
    let cancelled = false, client = null, beat = null, errors = 0;
    (async () => {
      try {
        const { Client } = await import("@stomp/stompjs");
        const SockJS = (await import("sockjs-client")).default;
        if (cancelled) return;
        const token = getToken();
        client = new Client({
          webSocketFactory: () => new SockJS(`${import.meta.env.VITE_API_URL || "http://localhost:9090"}/ws`),
          connectHeaders: token ? { Authorization: `Bearer ${token}` } : {},
          reconnectDelay: 5000,
          onConnect: () => {
            if (cancelled) return;
            errors = 0; setConnected(true);
            client.subscribe(`/topic/board/${boardId}`, (frame) => {
              let m; try { m = JSON.parse(frame.body); } catch { return; }
              if (cancelled || !m) return;
              if (m.type === "CHANGED") handlers.current.onChanged?.(m);
              else if (m.type === "CURSOR" && m.who) setPeople((p) => ({ ...p, [m.who]: { ...p[m.who], seen: Date.now(), x: m.x, y: m.y } }));
              else if (m.type === "PRESENCE" && m.who) setPeople((p) => { const n = { ...p }; if (m.state === "LEAVE") delete n[m.who]; else n[m.who] = { ...n[m.who], seen: Date.now() }; return n; });
            });
            client.publish({ destination: `/app/board/${boardId}/presence`, body: JSON.stringify({ state: "JOIN" }) });
            // after any (re)connection, whatever was missed in the gap is fetched
            if (everConnected.current) handlers.current.onReconnect?.();
            everConnected.current = true;
            clearInterval(beat);
            beat = setInterval(() => { try { client.publish({ destination: `/app/board/${boardId}/presence`, body: JSON.stringify({ state: "BEAT" }) }); } catch { /* reconnecting */ } }, BEAT_MS);
          },
          onWebSocketClose: () => { if (!cancelled) setConnected(false); },
          onDisconnect: () => { if (!cancelled) setConnected(false); },
          onStompError: () => { if (++errors >= 3) { try { client.deactivate(); } catch { /* already closed */ } if (!cancelled) setConnected(false); } },
        });
        client.activate();
        clientRef.current = client;
      } catch { /* sockets unavailable: the page keeps polling */ }
    })();
    return () => {
      cancelled = true; clearInterval(beat);
      try { if (client?.connected) client.publish({ destination: `/app/board/${boardId}/presence`, body: JSON.stringify({ state: "LEAVE" }) }); client?.deactivate(); } catch { /* closing anyway */ }
      clientRef.current = null; setConnected(false); setPeople({});
    };
  }, [boardId, enabled]);

  // someone who has not been heard from for 25 seconds is treated as gone
  useEffect(() => {
    if (!enabled) return undefined;
    const t = setInterval(() => setPeople((p) => { const n = {}; let changed = false; for (const [k, v] of Object.entries(p)) { if (Date.now() - v.seen < 25000) n[k] = v; else changed = true; } return changed ? n : p; }), 5000);
    return () => clearInterval(t);
  }, [enabled]);

  const sendCursor = useCallback((x, y) => {
    const c = clientRef.current; const now = Date.now();
    if (!c?.connected || now - lastCursor.current < 60) return;
    lastCursor.current = now;
    try { c.publish({ destination: `/app/board/${boardId}/cursor`, body: JSON.stringify({ x: Math.round(x), y: Math.round(y) }) }); } catch { /* dropped; the next move sends again */ }
  }, [boardId]);

  return { connected, people, sendCursor };
}
