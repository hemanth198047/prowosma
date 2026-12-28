import { lazy } from "react";
import { isChunkLoadError, reloadOnce } from "./staleApp";

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * `lazy()` for pages. A page's file can fail to load for a moment (Wi-Fi drop, the server restarting during a deploy, a proxy hiccup) or for good
 * (the file belongs to an older build). Try again a couple of times first; only if it still fails is it treated as an old build, and the app
 * reloads onto the new one (once, with the loop guard in staleApp). Errors that are not about loading a file pass straight through.
 */
export function loadWithRetry(factory, { tries = 3, delayMs = 600, onGiveUp = reloadOnce } = {}) {
  return (async () => {
    let last;
    for (let i = 0; i < tries; i += 1) {
      try { return await factory(); } catch (e) {
        last = e;
        if (!isChunkLoadError(e)) throw e;
        if (i < tries - 1) await wait(delayMs * (i + 1));
      }
    }
    try { onGiveUp?.(); } catch { /* reload not possible */ }
    throw last;
  })();
}

export const lazyWithRetry = (factory, options) => lazy(() => loadWithRetry(factory, options));
