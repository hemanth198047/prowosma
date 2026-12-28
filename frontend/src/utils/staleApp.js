/**
 * A page opened before a deploy keeps asking for files of the OLD build. Once the old files are gone, "open Meetings" fails with
 * "Failed to fetch dynamically imported module" and the whole app shows "Something went wrong". Nobody should have to clear their cache for that:
 * we notice it (a failed chunk, or /version.json saying a newer build is live) and reload onto the new build by ourselves.
 */
/* global __APP_VERSION__ */

const CHUNK_ERROR = /dynamically imported module|importing a module script failed|error loading dynamically imported module|ChunkLoadError|Unable to preload CSS|Loading (CSS )?chunk [\w-]+ failed/i;
const RELOAD_KEY = "prowosma.staleReloadAt";

export const currentVersion = () => (typeof __APP_VERSION__ === "string" ? __APP_VERSION__ : "dev");

/** True for the errors a browser raises when a lazily loaded file of an older build no longer exists. */
export function isChunkLoadError(err) {
  const text = typeof err === "string" ? err : `${err?.name || ""} ${err?.message || ""}`;
  return CHUNK_ERROR.test(text);
}

/** Reloads the page, but at most once every 30 seconds, so a real outage can never turn into a reload loop. Returns whether it reloaded. */
export function reloadOnce(now = Date.now()) {
  try {
    const last = Number(sessionStorage.getItem(RELOAD_KEY) || 0);
    if (now - last < 30000) return false;
    sessionStorage.setItem(RELOAD_KEY, String(now));
  } catch { /* storage blocked: reload anyway, once, below */ }
  window.location.reload();
  return true;
}

/** Throws away the offline caches of the old build, so the reload really fetches the new one. */
export async function freshReload() {
  // Only throw the saved copies away when the server can be reached: otherwise the reload would have nothing to show but the "can't reach" page.
  const reachable = (await fetchLiveVersion()) !== null;
  if (reachable) {
    try { if (typeof caches !== "undefined") await Promise.all((await caches.keys()).map((k) => caches.delete(k))); } catch { /* best effort */ }
    // update(), not unregister(): unregistering would also drop the browser's notification subscription.
    try { const reg = await navigator.serviceWorker?.getRegistration?.(); await reg?.update?.(); } catch { /* best effort */ }
  }
  window.location.reload();
}

/** The build id that is live on the server right now, or null when it can't be read (offline, or no /version.json). */
export async function fetchLiveVersion() {
  try {
    const res = await fetch(`/version.json?t=${Date.now()}`, { cache: "no-store" });
    if (!res.ok || !(res.headers.get("content-type") || "").includes("json")) return null;
    const v = (await res.json())?.version;
    return typeof v === "string" && v ? v : null;
  } catch { return null; }
}

/** Reload by itself when a lazily loaded file of the old build is gone. Call once at start-up. */
export function installStaleAppGuards() {
  // vite:preloadError is deliberately NOT cancelled with preventDefault(): cancelling makes the failed import() resolve to `undefined`, and React then
  // crashes with "Cannot read properties of undefined (reading 'default')", an error that looks like a bug instead of "the file is gone". Left
  // alone, the original "Failed to fetch dynamically imported module" error reaches lazyWithRetry and the page boundary, which know what to do.
  window.addEventListener("unhandledrejection", (e) => { if (isChunkLoadError(e.reason)) { e.preventDefault?.(); reloadOnce(); } });
}
