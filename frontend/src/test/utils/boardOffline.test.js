import { describe, it, expect } from "vitest";
import { flushQueue, isOffline, loadQueue, newOpId, saveQueue } from "../../utils/boardOffline";

const memory = () => { const m = new Map(); return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, v), removeItem: (k) => m.delete(k) }; };
const offline = () => Object.assign(new Error("Network Error"), { response: undefined });
const refused = (status, data = {}) => Object.assign(new Error("refused"), { response: { status, data } });

describe("offline queue", () => {
  it("treats only a missing answer as being offline", () => {
    expect(isOffline(offline())).toBe(true);
    expect(isOffline(refused(409))).toBe(false);
    expect(isOffline(null)).toBe(false);
  });

  it("keeps the queue across a reload, and clears storage when empty", () => {
    const st = memory();
    saveQueue("b1", [{ kind: "add", body: { opId: "op-1" } }], st);
    expect(loadQueue("b1", st)).toEqual([{ kind: "add", body: { opId: "op-1" } }]);
    expect(loadQueue("b2", st)).toEqual([]);
    saveQueue("b1", [], st);
    expect(st.getItem("prowosma.board.queue.b1")).toBeNull();
    st.setItem("prowosma.board.queue.bad", "{not json");
    expect(loadQueue("bad", st)).toEqual([]);
    expect(() => saveQueue("b1", [{ kind: "remove", eid: "e" }], { setItem() { throw new Error("blocked"); }, removeItem() {} })).not.toThrow();
  });

  it("makes different operation ids", () => { expect(newOpId()).not.toEqual(newOpId()); expect(newOpId()).toMatch(/^[A-Za-z0-9_-]{8,64}$/); });

  it("sends in order, stops at the first offline error and keeps the rest", async () => {
    const sent = [];
    const q = [{ id: 1 }, { id: 2 }, { id: 3 }];
    const r = await flushQueue(q, async (op) => { if (op.id === 2) throw offline(); sent.push(op.id); return { id: op.id }; });
    expect(sent).toEqual([1]);
    expect(r.applied).toHaveLength(1);
    expect(r.left.map((o) => o.id)).toEqual([2, 3]);
    expect(r.dropped).toEqual([]);
  });

  it("does not force through a change someone else got in front of, and reports the server's version", async () => {
    const q = [{ id: 1 }, { id: 2 }];
    const r = await flushQueue(q, async (op) => { if (op.id === 1) throw refused(409, { code: "STALE", current: { id: "e1", rev: 9 } }); return { ok: true }; });
    expect(r.dropped).toEqual([{ op: { id: 1 }, status: 409, code: "STALE", current: { id: "e1", rev: 9 } }]);
    expect(r.applied).toHaveLength(1);
    expect(r.left).toEqual([]);
  });

  it("drops a change to something that no longer exists and carries on", async () => {
    const r = await flushQueue([{ id: 1 }, { id: 2 }], async (op) => { if (op.id === 1) throw refused(404); return {}; });
    expect(r.dropped[0].status).toBe(404);
    expect(r.applied).toHaveLength(1);
  });
});
