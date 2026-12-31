/**
 * Changes made while the connection is down. They are kept in order and sent again when it is back.
 *
 * - A new item carries an operation id, so sending it twice (the answer was lost, or the page reloaded) can never make two.
 * - An edit carries the revision the person was looking at. If someone else changed the item meanwhile, the server says STALE:
 *   the edit is NOT forced through; it is dropped and reported, and the server's version is shown.
 * - Only "no answer at all" counts as being offline. Any real answer from the server (even a refusal) means the change was seen.
 * - Every change has its own id (qid). An item made offline has a temporary id ("local-<opId>"); once the server has made it, the temporary id is replaced by
 *   the real one in every later change that mentions it (edits, removals, connector ends), and an edit made after one of our own earlier edits to the same item
 *   continues from the revision that earlier edit produced, so a person's own offline edits never collide with each other.
 *   A change that depends on an item the server refused is dropped, not guessed at.
 * The queue is kept in localStorage when it is available, so a reload does not lose it; if storage is blocked it stays in memory.
 */
const key = (boardId) => `prowosma.board.queue.${boardId}`;

export const newOpId = () => `op-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
export const isOffline = (err) => !!err && !err.response;

const qidOf = () => `q-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
export const withQid = (op) => (op.qid ? op : { ...op, qid: qidOf() });

export function loadQueue(boardId, storage = globalThis.localStorage) {
  try { const raw = storage?.getItem(key(boardId)); const q = raw ? JSON.parse(raw) : []; return Array.isArray(q) ? q.slice(0, 500).map(withQid) : []; } catch { return []; }
}
export function saveQueue(boardId, queue, storage = globalThis.localStorage) {
  try { if (queue.length) storage?.setItem(key(boardId), JSON.stringify(queue.slice(0, 500))); else storage?.removeItem(key(boardId)); } catch { /* blocked storage: memory only */ }
}

const isLocal = (v) => typeof v === "string" && v.startsWith("local-");
const mentions = (op) => [op.eid, op.body?.from, op.body?.to].filter(isLocal);
const remap = (op, ids) => {
  const c = { ...op, body: op.body ? { ...op.body } : op.body };
  if (isLocal(c.eid) && ids[c.eid]) c.eid = ids[c.eid];
  if (c.body) for (const k of ["from", "to"]) if (isLocal(c.body[k]) && ids[c.body[k]]) c.body[k] = ids[c.body[k]];
  return c;
};

/**
 * Sends the queue in order. `send(op)` must perform the request and throw the axios error on failure.
 * Stops at the first "offline" error and keeps that change and everything after it (already updated with the real ids and revisions learned so far).
 * Returns { left, applied, dropped, ids }. dropped entries say why: { op, status, code, current }.
 */
export async function flushQueue(queue, send) {
  let left = queue.map(withQid);
  const applied = [], dropped = [], ids = {};
  while (left.length) {
    const op = remap(left[0], ids);
    if (mentions(op).length) {
      dropped.push({ op, status: 0, code: "DEPENDENCY_DROPPED" });
      left.shift();
      continue;
    }
    try {
      const result = await send(op);
      applied.push({ op, result });
      left.shift();
      if (op.kind === "add" && result?.id && op.body?.opId) ids[`local-${op.body.opId}`] = result.id;
      const eid = op.kind === "add" ? result?.id : op.eid;
      left = left.map((o) => {
        const r = remap(o, ids);
        if (r.kind === "patch" && eid && r.eid === eid && result?.rev != null) r.body.baseRev = result.rev;
        return r;
      });
    } catch (err) {
      if (isOffline(err)) { left[0] = op; break; }
      dropped.push({ op, status: err.response.status, code: err.response.data?.code, current: err.response.data?.current });
      left.shift();
    }
  }
  return { left, applied, dropped, ids };
}
