import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { renderHook, act, waitFor } from "@testing-library/react";

vi.mock("@stomp/stompjs", () => ({
  Client: class {
    constructor(config) {
      this.config = config; this.connected = true; this.subs = {};
      this.activate = vi.fn(); this.deactivate = vi.fn(); this.publish = vi.fn();
      this.subscribe = vi.fn((dest, cb) => { this.subs[dest] = cb; });
      (globalThis.__boardClients ||= []).push(this);
    }
  },
}));
vi.mock("sockjs-client", () => ({ default: class { constructor(url) { this.url = url; } } }));
vi.mock("../../api/client", () => ({ getToken: vi.fn(() => "jwt-9") }));
import { useBoardLive } from "../../hooks/useBoardLive";

const frame = (o) => ({ body: JSON.stringify(o) });
const start = async (enabled = true, handlers = {}) => {
  const r = renderHook(() => useBoardLive("b1", enabled, handlers));
  await waitFor(() => expect(globalThis.__boardClients.length).toBe(enabled ? 1 : 0));
  return r;
};

beforeEach(() => { globalThis.__boardClients = []; });
afterEach(() => vi.useRealTimers());

describe("useBoardLive", () => {
  it("does not connect while live boards are off", async () => {
    renderHook(() => useBoardLive("b1", false));
    await new Promise((r) => setTimeout(r, 30));
    expect(globalThis.__boardClients).toHaveLength(0);
  });

  it("connects with the token, listens only to this board and says it joined", async () => {
    const { result } = await start();
    const c = globalThis.__boardClients[0];
    expect(c.config.connectHeaders).toEqual({ Authorization: "Bearer jwt-9" });
    act(() => c.config.onConnect());
    expect(c.subscribe).toHaveBeenCalledWith("/topic/board/b1", expect.any(Function));
    expect(JSON.parse(c.publish.mock.calls[0][0].body)).toEqual({ state: "JOIN" });
    expect(c.publish.mock.calls[0][0].destination).toBe("/app/board/b1/presence");
    expect(result.current.connected).toBe(true);
  });

  it("turns a nudge into a call to fetch changes, and learns about people from cursors and presence", async () => {
    const onChanged = vi.fn();
    const { result } = await start(true, { onChanged });
    const c = globalThis.__boardClients[0];
    act(() => c.config.onConnect());
    const on = c.subs["/topic/board/b1"];
    act(() => on(frame({ type: "CHANGED", rev: 12, by: "ann@x.com" })));
    expect(onChanged).toHaveBeenCalledWith({ type: "CHANGED", rev: 12, by: "ann@x.com" });
    act(() => on(frame({ type: "CURSOR", who: "ann@x.com", x: 40, y: 50 })));
    expect(result.current.people["ann@x.com"]).toMatchObject({ x: 40, y: 50 });
    act(() => on(frame({ type: "PRESENCE", who: "bob@x.com", state: "JOIN" })));
    expect(Object.keys(result.current.people).sort()).toEqual(["ann@x.com", "bob@x.com"]);
    act(() => on(frame({ type: "PRESENCE", who: "bob@x.com", state: "LEAVE" })));
    expect(Object.keys(result.current.people)).toEqual(["ann@x.com"]);
    act(() => on({ body: "not json" })); // ignored, no crash
  });

  it("asks for a catch-up after a reconnection, not after the first connection", async () => {
    const onReconnect = vi.fn();
    await start(true, { onReconnect });
    const c = globalThis.__boardClients[0];
    act(() => c.config.onConnect());
    expect(onReconnect).not.toHaveBeenCalled();
    act(() => c.config.onWebSocketClose());
    act(() => c.config.onConnect());
    expect(onReconnect).toHaveBeenCalledTimes(1);
  });

  it("holds cursor sends back and says it left when closed", async () => {
    const { result, unmount } = await start();
    const c = globalThis.__boardClients[0];
    act(() => c.config.onConnect());
    c.publish.mockClear();
    act(() => { result.current.sendCursor(10.4, 20.6); result.current.sendCursor(11, 21); });
    expect(c.publish).toHaveBeenCalledTimes(1);
    expect(JSON.parse(c.publish.mock.calls[0][0].body)).toEqual({ x: 10, y: 21 });
    c.publish.mockClear();
    unmount();
    expect(JSON.parse(c.publish.mock.calls[0][0].body)).toEqual({ state: "LEAVE" });
    expect(c.deactivate).toHaveBeenCalled();
  });

  it("gives up on a connection the server keeps refusing", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    await start();
    const c = globalThis.__boardClients[0];
    act(() => c.config.onConnect());
    for (let i = 0; i < 3; i++) act(() => c.config.onStompError({ headers: { message: "Access denied" } }));
    expect(c.deactivate).toHaveBeenCalled();
  });
});
