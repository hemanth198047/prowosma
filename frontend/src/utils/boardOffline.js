/**
 * Changes made while the connection is down. They are kept in order and sent again when it is back.
 *
 * - A new item carries an operation id, so sending it twice (the answer was lost, or the page reloaded) can never make two.
 * - An edit carries the revision the person was looking at. If someone else changed the item meanwhile, the server says STALE:
 *   the edit is NOT forced through; it is dropped and reported, and the server's version is shown.
 * - Only "no answer at all" counts as being offline. Any real answer from the server (even a refusal) means the change was seen.
 * The queue is kept in localStorage when it is available, so a reload does not lose it; if storage is blocked it stays in memory.
 */
const key = (boardId) => `prowosma.board.queue.${boardId}`;

export const newOpId = () => `op-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
export const isOffline = (err) => !!err && !err.response;

export function loadQueue(boardId, storage = globalThis.localStorage) {
  try { const raw = storage?.getItem(key(boardId)); const q = raw ? JSON.parse(raw) : []; return Array.isArray(q) ? q.slice(0, 500) : []; } catch { return []; }
}
export function saveQueue(boardId, queue, storage = globalThis.localStorage) {
  try { if (queue.length) storage?.setItem(key(boardId), JSON.stringify(queue.slice(0, 500))); else storage?.removeItem(key(boardId)); } catch { /* blocked storage: memory only */ }
}

/**
 * Sends the queue in order. `send(op)` must perform the request and throw the axios error on failure.
 * Stops at the first "offline" error and keeps that change and everything after it. Returns { left, applied, dropped }.
 * dropped entries say why: { op, status, code, current }.
 */
export async function flushQueue(queue, send) {
  const left = [...queue], applied = [], dropped = [];
  while (left.length) {
    const op = left[0];
    try { const result = await send(op); applied.push({ op, result }); left.shift(); }
    catch (err) {
      if (isOffline(err)) break;
      dropped.push({ op, status: err.response.status, code: err.response.data?.code, current: err.response.data?.current });
      left.shift();
    }
  }
  return { left, applied, dropped };
}
