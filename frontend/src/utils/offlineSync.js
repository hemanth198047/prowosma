import { useEffect, useState } from "react";
import { apiErrorMessage } from "./apiError";

/**
 * Offline edit queue.
 *
 * Safety rules (the earlier version had none of them and was not used by anything):
 *  - Every queued request carries who made it and in which workspace. Only that person, in that workspace, ever sees or replays it,
 *    so a second person signing in on the same browser cannot send, read or discard the first person's edits.
 *  - Only PUT, PATCH and DELETE are queued. A POST that is replayed after a lost reply would create a second record, and the server has no
 *    idempotency keys yet, so creating things offline is refused rather than risked.
 *  - Requests replay in the order they were made. A network failure stops the replay and keeps everything for the next try.
 *  - A request the server refuses (for example 409 because someone else changed the record, or 403/404) is not retried. It moves to a list of
 *    conflicts for the person to see and decide about.
 *  - clearOfflineQueue(email) removes that person's rows only (other tabs may hold other people) and is called on sign-out. An expired session does not clear
 *    anything: a 401 on replay keeps the edits until the person signs in again.
 * Not done: nothing in the app calls queueRequest yet; deciding which screens may save offline is a product choice. No view of the conflicts exists yet.
 */

const DB_NAME = "prowosma_offline", DB_VERSION = 2, STORE = "pending_requests";
const QUEUEABLE = new Set(["PUT", "PATCH", "DELETE"]);

/** The browser-backed store. Replaceable for tests. */
function indexedDbStore() {
  let db = null;
  const open = () => db ? Promise.resolve(db) : new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = (e) => { const d = e.target.result; if (d.objectStoreNames.contains(STORE)) d.deleteObjectStore(STORE); d.createObjectStore(STORE, { keyPath: "id", autoIncrement: true }); };
    req.onsuccess = (e) => { db = e.target.result; resolve(db); };
    req.onerror = () => reject(req.error);
  });
  const run = async (mode, fn) => { const d = await open(); return new Promise((resolve, reject) => { const tx = d.transaction(STORE, mode); const r = fn(tx.objectStore(STORE)); r.onsuccess = () => resolve(r.result); r.onerror = () => reject(r.error); }); };
  return { add: (row) => run("readwrite", (s) => s.add(row)), all: () => run("readonly", (s) => s.getAll()), put: (row) => run("readwrite", (s) => s.put(row)), remove: (id) => run("readwrite", (s) => s.delete(id)), clear: () => run("readwrite", (s) => s.clear()) };
}

let store = null;
const getStore = () => store || (store = indexedDbStore());
/** For tests. */
export function useStoreForTests(s) { store = s; }

export class OfflineRefused extends Error { constructor(message) { super(message); this.name = "OfflineRefused"; } }

const mine = (who) => (r) => r.userEmail === who.userEmail && r.workspaceId === who.workspaceId;
const need = (who) => { if (!who || !who.userEmail || !who.workspaceId) throw new OfflineRefused("Sign in first: edits can only be saved for a signed-in person in a workspace."); };

export async function queueRequest(who, method, url, data) {
  need(who); const m = String(method || "").toUpperCase();
  if (!QUEUEABLE.has(m)) throw new OfflineRefused("Only changes to existing records can be saved offline. Creating something needs a connection.");
  if (typeof url !== "string" || !url.startsWith("/") || url.startsWith("//") || url.includes("\\")) throw new OfflineRefused("That address can't be saved for later.");
  return getStore().add({ userEmail: who.userEmail, workspaceId: who.workspaceId, method: m, url, data: data ?? null, timestamp: Date.now(), status: "PENDING" });
}

export async function getPendingRequests(who) { need(who); return (await getStore().all()).filter(mine(who)).filter((r) => r.status === "PENDING").sort((a, b) => a.id - b.id); }
export async function getConflicts(who) { need(who); return (await getStore().all()).filter(mine(who)).filter((r) => r.status === "REJECTED").sort((a, b) => a.id - b.id); }
export async function discardConflict(who, id) { need(who); const row = (await getStore().all()).find((r) => r.id === id); if (row && mine(who)(row) && row.status === "REJECTED") await getStore().remove(id); }
/** Removes one person's waiting edits and conflicts (all their workspaces). Other people's rows, kept for them in other tabs, are untouched. */
export async function clearOfflineQueue(userEmail) {
  if (!userEmail) return;
  for (const r of await getStore().all()) if (r.userEmail === userEmail) await getStore().remove(r.id);
}

/** Replays this person's waiting edits, oldest first. Returns { replayed, rejected, stopped }. */
export async function replayQueue(who, client) {
  const pending = await getPendingRequests(who); let replayed = 0, rejected = 0, stopped = false;
  for (const item of pending) {
    try {
      await client.request({ method: item.method, url: item.url, data: item.data, headers: { "X-Workspace-Id": item.workspaceId } });
      await getStore().remove(item.id); replayed++;
    } catch (e) {
      const status = e?.response?.status;
      if (!status || status >= 500 || status === 429 || status === 423 || status === 408 || status === 401) { stopped = true; break; }   // no answer, expired sign-in, or the server is struggling: keep everything and try again later, in order
      await getStore().put({ ...item, status: "REJECTED", rejectedAt: Date.now(), reason: apiErrorMessage(e, `The server refused it (${status}).`), httpStatus: status }); rejected++;
    }
  }
  return { replayed, rejected, stopped };
}

/** Watches the connection and replays this person's edits when it returns. */
export function useOnlineStatus(who, client) {
  const [online, setOnline] = useState(typeof navigator === "undefined" ? true : navigator.onLine);
  const [pendingCount, setPendingCount] = useState(0);
  const email = who?.userEmail, ws = who?.workspaceId;
  useEffect(() => {
    if (!email || !ws) { setPendingCount(0); return undefined; }
    const me = { userEmail: email, workspaceId: ws };
    const refresh = () => getPendingRequests(me).then((p) => setPendingCount(p.length)).catch(() => {});
    const goOnline = async () => { setOnline(true); try { await replayQueue(me, client); } catch { /* try again next time */ } refresh(); };
    const goOffline = () => setOnline(false);
    window.addEventListener("online", goOnline); window.addEventListener("offline", goOffline); refresh();
    return () => { window.removeEventListener("online", goOnline); window.removeEventListener("offline", goOffline); };
  }, [email, ws, client]);
  return { online, pendingCount };
}
