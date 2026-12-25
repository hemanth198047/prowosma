import { describe, it, expect, beforeEach, vi } from "vitest";
import { queueRequest, getPendingRequests, getConflicts, discardConflict, clearOfflineQueue, replayQueue, useStoreForTests, OfflineRefused } from "../../utils/offlineSync";

function memoryStore() {
  let rows = [], next = 1;
  return { add: async (r) => { const row = { ...r, id: next++ }; rows.push(row); return row.id; }, all: async () => rows.map((r) => ({ ...r })), put: async (r) => { rows = rows.map((x) => (x.id === r.id ? { ...r } : x)); }, remove: async (id) => { rows = rows.filter((x) => x.id !== id); }, clear: async () => { rows = []; } };
}
const asa = { userEmail: "a@x.com", workspaceId: "w1" }, asb = { userEmail: "b@x.com", workspaceId: "w1" }, asaElsewhere = { userEmail: "a@x.com", workspaceId: "w2" };
const err = (status) => Object.assign(new Error("x"), status ? { response: { status, data: { message: `refused ${status}` } } } : {});

beforeEach(() => useStoreForTests(memoryStore()));

describe("offline queue", () => {
  it("keeps one person's edits away from another person and from another workspace", async () => {
    await queueRequest(asa, "PUT", "/tasks/1", { title: "mine" });
    expect(await getPendingRequests(asa)).toHaveLength(1);
    expect(await getPendingRequests(asb)).toHaveLength(0);
    expect(await getPendingRequests(asaElsewhere)).toHaveLength(0);
    const client = { request: vi.fn().mockResolvedValue({}) };
    expect(await replayQueue(asb, client)).toEqual({ replayed: 0, rejected: 0, stopped: false });
    expect(client.request).not.toHaveBeenCalled();                                  // b signing in cannot send a's edit under b's session
  });

  it("refuses creating things and anything without a signed-in person", async () => {
    await expect(queueRequest(asa, "POST", "/tasks", {})).rejects.toBeInstanceOf(OfflineRefused);
    await expect(queueRequest(null, "PUT", "/tasks/1", {})).rejects.toBeInstanceOf(OfflineRefused);
    await expect(queueRequest(asa, "PUT", "https://elsewhere.example/x", {})).rejects.toBeInstanceOf(OfflineRefused);
    await expect(queueRequest(asa, "PUT", "//elsewhere.example/x", {})).rejects.toBeInstanceOf(OfflineRefused);
  });

  it("replays in order with the workspace the edit was made in, and removes what went through", async () => {
    await queueRequest(asa, "PUT", "/a", {}); await queueRequest(asa, "DELETE", "/b");
    const seen = []; const client = { request: vi.fn(async (c) => { seen.push([c.url, c.headers["X-Workspace-Id"]]); }) };
    expect(await replayQueue(asa, client)).toEqual({ replayed: 2, rejected: 0, stopped: false });
    expect(seen).toEqual([["/a", "w1"], ["/b", "w1"]]);
    expect(await getPendingRequests(asa)).toHaveLength(0);
  });

  it("stops at a network failure and keeps everything, in order", async () => {
    await queueRequest(asa, "PUT", "/a", {}); await queueRequest(asa, "PUT", "/b", {}); await queueRequest(asa, "PUT", "/c", {});
    const client = { request: vi.fn().mockResolvedValueOnce({}).mockRejectedValueOnce(err(0)) };
    const r = await replayQueue(asa, client);
    expect(r).toEqual({ replayed: 1, rejected: 0, stopped: true });
    expect((await getPendingRequests(asa)).map((x) => x.url)).toEqual(["/b", "/c"]);
    expect(client.request).toHaveBeenCalledTimes(2);
  });

  it("moves an edit the server refused into the conflicts list and carries on with the rest", async () => {
    await queueRequest(asa, "PUT", "/a", {}); await queueRequest(asa, "PUT", "/b", {});
    const client = { request: vi.fn().mockRejectedValueOnce(err(409)).mockResolvedValueOnce({}) };
    expect(await replayQueue(asa, client)).toEqual({ replayed: 1, rejected: 1, stopped: false });
    const c = await getConflicts(asa); expect(c).toHaveLength(1); expect(c[0].reason).toBe("refused 409"); expect(c[0].url).toBe("/a");
    expect(await getPendingRequests(asa)).toHaveLength(0);
    expect(await getConflicts(asb)).toHaveLength(0);
    await discardConflict(asb, c[0].id); expect(await getConflicts(asa)).toHaveLength(1);   // someone else cannot discard it
    await discardConflict(asa, c[0].id); expect(await getConflicts(asa)).toHaveLength(0);
  });

  it("does not give up on a server error or throttling", async () => {
    await queueRequest(asa, "PUT", "/a", {});
    for (const s of [500, 503, 429, 401, 408]) { const r = await replayQueue(asa, { request: vi.fn().mockRejectedValue(err(s)) }); expect(r.stopped).toBe(true); expect(await getPendingRequests(asa)).toHaveLength(1); }
  });

  it("on sign-out removes only that person's rows", async () => {
    await queueRequest(asa, "PUT", "/a", {}); await queueRequest(asaElsewhere, "PUT", "/a2", {}); await queueRequest(asb, "PUT", "/b", {});
    await clearOfflineQueue("a@x.com");
    expect(await getPendingRequests(asa)).toHaveLength(0); expect(await getPendingRequests(asaElsewhere)).toHaveLength(0);
    expect(await getPendingRequests(asb)).toHaveLength(1);
    await clearOfflineQueue(undefined); expect(await getPendingRequests(asb)).toHaveLength(1);
  });
});
