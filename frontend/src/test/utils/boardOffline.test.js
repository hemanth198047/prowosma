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
    expect(loadQueue("b1", st)).toEqual([{ kind: "add", body: { opId: "op-1" }, qid: expect.any(String) }]);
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
    expect(r.dropped).toEqual([{ op: expect.objectContaining({ id: 1 }), status: 409, code: "STALE", current: { id: "e1", rev: 9 } }]);
    expect(r.applied).toHaveLength(1);
    expect(r.left).toEqual([]);
  });

  it("drops a change to something that no longer exists and carries on", async () => {
    const r = await flushQueue([{ id: 1 }, { id: 2 }], async (op) => { if (op.id === 1) throw refused(404); return {}; });
    expect(r.dropped[0].status).toBe(404);
    expect(r.applied).toHaveLength(1);
  });

  it("replaces the temporary id of a new item with the real one in later changes, and continues a person's own edits from the revision the earlier one produced", async () => {
    const q = [
      { kind: "add", body: { opId: "op-1", type: "STICKY" } },
      { kind: "add", body: { opId: "op-2", type: "CONNECTOR", from: "local-op-1", to: "real-9" } },
      { kind: "patch", eid: "real-9", body: { baseRev: 4, text: "a" } },
      { kind: "patch", eid: "real-9", body: { baseRev: 4, x: 5 } },
      { kind: "remove", eid: "local-op-1" },
    ];
    const seen = [];
    const r = await flushQueue(q, async (op) => {
      seen.push(JSON.parse(JSON.stringify(op)));
      if (op.kind === "add" && op.body.opId === "op-1") return { id: "real-1", rev: 7 };
      if (op.kind === "add") return { id: "real-2", rev: 8 };
      if (op.kind === "patch" && op.body.text) return { id: "real-9", rev: 5 };
      return { id: "real-9", rev: 6 };
    });
    expect(seen[1].body.from).toBe("real-1");
    expect(seen[2].body.baseRev).toBe(4);
    expect(seen[3].body.baseRev).toBe(5);
    expect(seen[4].eid).toBe("real-1");
    expect(r.dropped).toEqual([]);
    expect(r.left).toEqual([]);
  });

  it("drops a change that depends on a new item the server refused, instead of guessing", async () => {
    const q = [{ kind: "add", body: { opId: "op-1" } }, { kind: "patch", eid: "local-op-1", body: { baseRev: 0, text: "x" } }, { kind: "add", body: { opId: "op-3", from: "local-op-1", to: "r" } }, { kind: "add", body: { opId: "op-4" } }];
    const sent = [];
    const r = await flushQueue(q, async (op) => { sent.push(op.body.opId); if (op.body.opId === "op-1") throw refused(400, { code: "INVALID" }); return { id: "ok", rev: 1 }; });
    expect(sent).toEqual(["op-1", "op-4"]);
    expect(r.dropped.map((d) => d.code)).toEqual(["INVALID", "DEPENDENCY_DROPPED", "DEPENDENCY_DROPPED"]);
  });

  it("hands back the rest already carrying the real ids when the connection drops half-way", async () => {
    const q = [{ kind: "add", body: { opId: "op-1" } }, { kind: "patch", eid: "local-op-1", body: { baseRev: 0, text: "x" } }];
    const r = await flushQueue(q, async (op) => { if (op.kind === "patch") throw offline(); return { id: "real-1", rev: 3 }; });
    expect(r.left).toHaveLength(1);
    expect(r.left[0].eid).toBe("real-1");
    expect(r.left[0].qid).toBeTruthy();
  });
});
