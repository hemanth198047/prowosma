import axios from "axios";
import { stripNullItems } from "../utils/cleanResponse";

/* ── Global "background work in progress" tracker ────────────────
 * Every real network call (not served from the GET cache) increments
 * this counter on the way out and decrements it on the way back,
 * success or failure. GlobalLoadingBar subscribes to it so the whole
 * app gets a visible "something is happening" indicator automatically,
 * without every single handler needing to manage its own loading state.
 */
let activeRequests = 0;
const loadingListeners = new Set();

function notifyLoadingListeners() {
  loadingListeners.forEach((cb) => cb());
}

export function subscribeToLoading(callback) {
  loadingListeners.add(callback);
  return () => loadingListeners.delete(callback);
}

export function getActiveRequestCount() {
  return activeRequests;
}

function beginTrackedRequest(config) {
  if (!config._servedFromCache) {
    activeRequests += 1;
    notifyLoadingListeners();
  }
}

function endTrackedRequest(config) {
  if (config && !config._servedFromCache) {
    activeRequests = Math.max(0, activeRequests - 1);
    notifyLoadingListeners();
  }
}

/* ── Redirect seam ───────────────────────────────────────────────
 * The one place that hard-navigates to the login page after a 401.
 * Kept as a tiny object (rather than an inline `window.location.href =`)
 * so tests can observe "the app tried to leave this page" — jsdom can't
 * actually navigate, which is how this went unnoticed.
 */
export const navigation = {
  toLogin() { window.location.href = "/login"; },
};

/* Pages a signed-out person is *supposed* to be on. A 401 while on one of
 * these is expected (wrong password while accepting an invite, a background
 * call made after the page cleared the old session, ...) and must never
 * bounce them off the page they're using. "/login" is matched with
 * includes() because it's also reached as e.g. "/login?email=...". */
function isPublicPage(pathname) {
  return pathname.includes("/login")
    || pathname.startsWith("/sign/")
    || pathname.startsWith("/invite/accept")
    || pathname.startsWith("/auth/magic");
}

const client = axios.create({
  // Was hardcoded to "http://localhost:9090/api" unconditionally — worked
  // fine for local `npm run dev` (where the backend really is on
  // localhost:9090), but breaks the moment frontend and backend run in
  // separate containers, since the frontend container's "localhost" is
  // not the backend container. VITE_API_URL was already an established
  // convention elsewhere in this codebase (useWebSocket.js,
  // DeveloperPortal.jsx) as a *bare origin* with no /api suffix — matching
  // that here rather than inventing a second, incompatible convention.
  // Falls back to the exact original hardcoded value, so local dev
  // behavior is completely unchanged unless something explicitly opts in.
  baseURL: (import.meta.env.VITE_API_URL || "http://localhost:9090") + "/api",
  headers: { "Content-Type": "application/json" },
  timeout: 60000,
});

/* ── GET cache (30s TTL) ─────────────────────────────────────── */
const cache = new Map();
const CACHE_TTL = 30_000;

/* ── Token helper — reads from sessionStorage using tab key ──── */
export function getToken() {
  // 1. sessionStorage — tab-keyed token set by AuthContext on regular login
  for (const key of Object.keys(sessionStorage)) {
    if (key.endsWith("__token") || key === "token") {
      const val = sessionStorage.getItem(key);
      if (val) return val;
    }
  }
  // 2. localStorage — set by social/OAuth login and magic link flows
  const lsToken = localStorage.getItem("token");
  if (lsToken) return lsToken;
  return null;
}

function getWorkspaceId() {
  // sessionStorage — tab-keyed workspace, and ONLY this. See
  // AuthContext.jsx's tab-isolation comment: activeWorkspace is
  // deliberately per-tab, not shared across the browser.
  //
  // This used to also fall back to localStorage.activeWorkspace. That's
  // exactly what AuthContext.getInitialWorkspace() was written to avoid —
  // but this fallback bypassed that protection at the network layer.
  // Concretely: log in as User A (their workspace gets written to
  // localStorage as a byproduct of setActiveWorkspace), then in a NEW tab
  // log in as invited User B, who has never selected a workspace in THIS
  // tab. Every request from B's tab — including the very first
  // "GET /api/workspaces" call used to auto-select B's own workspace —
  // would silently carry User A's stale workspace id in X-Workspace-Id.
  // The backend's WorkspaceFilter correctly rejects that (B isn't a
  // member of A's workspace) with a 403, ProtectedRoute swallows the
  // error, and B lands on "create/select a workspace" even though they
  // already belong to one. Removing the fallback here makes the header
  // consistently reflect only what THIS tab actually chose.
  for (const key of Object.keys(sessionStorage)) {
    if (key.endsWith("__activeWorkspace")) {
      try {
        const ws = JSON.parse(sessionStorage.getItem(key));
        if (ws?.id) return ws.id;
      } catch { /* malformed sessionStorage entry — skip and fall through */ }
    }
  }
  return null;
}

/* ── Request interceptor ─────────────────────────────────────── */
client.interceptors.request.use((config) => {
  // Re-attach token on every request in case client.defaults was reset by HMR
  if (!config.headers["Authorization"]) {
    const token = getToken();
    if (token) config.headers["Authorization"] = `Bearer ${token}`;
  }

  // Workspace ID header
  if (!config.headers["X-Workspace-Id"]) {
    const wsId = getWorkspaceId();
    if (wsId) config.headers["X-Workspace-Id"] = wsId;
  }

  // Serve cached GET response if fresh (fix: actually use the cached adapter)
  if (config.method === "get" && !config._noCache) {
    // Include workspace ID in cache key so switching workspaces gets fresh data
    const wsId = config.headers["X-Workspace-Id"] || getWorkspaceId() || "";
    const cacheKey = wsId + "|" + config.url + JSON.stringify(config.params || {});
    const cached = cache.get(cacheKey);
    if (cached && Date.now() - cached.ts < CACHE_TTL) {
      config._servedFromCache = true; // instant - no real wait, don't show the loading bar for this
      config.adapter = () => Promise.resolve({
        data:       cached.data.data,
        status:     200,
        statusText: "OK (cached)",
        headers:    cached.data.headers,
        config,
        request:    {},
      });
    }
  }

  beginTrackedRequest(config);
  return config;
});

/* ── Response interceptor ────────────────────────────────────── */
client.interceptors.response.use(
  (response) => {
    endTrackedRequest(response.config);

    // A web page where data was expected: a proxy or a server that is mid-restart answers "200" with its own HTML page. Pages read that
    // as a list or an object and crash ("x.map is not a function"); turning it into a normal failed request lets their error handling run.
    if (isHtmlInsteadOfData(response)) {
      const err = new Error("The server sent a web page instead of data. Please try again in a moment.");
      err.config = response.config; err.response = { ...response, status: 502 }; err.code = "ERR_BAD_RESPONSE";
      return Promise.reject(err);
    }

    // A `null` entry inside a list would blank any page that maps over it: drop those once, for every page.
    const asked = response?.config?.responseType;
    if (asked !== "blob" && asked !== "arraybuffer" && asked !== "stream") stripNullItems(response.data);

    // Cache successful GET responses
    if (response.config.method === "get" && !response.config._noCache) {
      const wsId2 = response.config.headers["X-Workspace-Id"] || getWorkspaceId() || "";
      const cacheKey = wsId2 + "|" + response.config.url +
        JSON.stringify(response.config.params || {});
      cache.set(cacheKey, { data: response, ts: Date.now() });
    }

    // Any successful WRITE (POST/PUT/PATCH/DELETE) invalidates the whole
    // GET cache. Previously nothing did this automatically — a create/
    // update/delete would succeed, but the very next GET for the same
    // resource (e.g. re-fetching a list right after creating an item in
    // it) could still be served a pre-mutation cached response for up to
    // 30s, making the change look like it "didn't take" until a hard
    // refresh reset the (in-memory, page-scoped) cache. A precise
    // per-resource invalidation would need to know every OTHER cache key
    // a given mutation could affect (e.g. creating a task can also affect
    // dashboard summaries, project task-counts, meeting continuity, etc.)
    // — clearing everything is simpler and correct; the cache is a 30s
    // performance optimization, not something callers should have to
    // reason about for correctness. (_noCache is a GET-only concept —
    // whether a request opted out of being cached has no bearing on
    // whether a write should invalidate what's already cached.)
    if (response.config.method !== "get") {
      cache.clear();
    }
    return response;
  },
  (error) => {
    endTrackedRequest(error.config);

    // 401 — token expired: clear session and redirect to login
    if (isSessionFailure(error)) {
      for (const key of Object.keys(sessionStorage)) {
        if (key.endsWith("__token") || key.endsWith("__user") ||
            key.endsWith("__activeWorkspace")) {
          sessionStorage.removeItem(key);
        }
      }
      delete client.defaults.headers.common["Authorization"];
      if (!isPublicPage(window.location.pathname)) {
        navigation.toLogin();
      }
    }

    // Auto-retry once on network timeout
    const config = error.config;
    if (!config?._retry && error.code === "ECONNABORTED") {
      config._retry = true;
      return client(config);
    }

    // A read that failed because the connection dropped, or because the server was restarting (502/503/504), is tried again twice with a
    // short wait, so a deploy or a Wi-Fi hiccup is invisible instead of an error page. Only reads: a write is never repeated by itself.
    if (config && shouldRetryRead(error) && (config._readTries || 0) < READ_RETRIES) {
      config._readTries = (config._readTries || 0) + 1;
      config.headers = { ...config.headers };
      return new Promise((resolve) => setTimeout(resolve, READ_RETRY_DELAY_MS * config._readTries)).then(() => client(config));
    }

    return Promise.reject(error);
  }
);

const READ_RETRIES = 2;
export const READ_RETRY_DELAY_MS = typeof import.meta !== "undefined" && import.meta.env?.MODE === "test" ? 1 : 700;
/** True for a GET that failed in a way that is usually gone a moment later (no answer at all, or the server restarting). */
export function shouldRetryRead(error) {
  const cfg = error?.config;
  if (!cfg || String(cfg.method || "get").toLowerCase() !== "get" || cfg._noRetry) return false;
  if (cfg.responseType === "stream") return false;
  const status = error?.response?.status;
  if (status == null) return error?.code === "ERR_NETWORK" || error?.message === "Network Error";
  return status === 502 || status === 503 || status === 504;
}

/**
 * Whether a failed request means "your sign-in is no longer valid" (so: sign out and go to the login page). Almost every 401 does, but a
 * wrong password typed into "delete my account" is also answered 401, and that must only say "incorrect password", not throw the person out.
 */
export function isSessionFailure(error) {
  if (error?.response?.status !== 401) return false;
  const cfg = error.config || {};
  const url = String(cfg.url || "").split("?")[0];
  if (String(cfg.method || "").toLowerCase() === "delete" && /\/users\/me\/?$/.test(url)) return false;
  return true;
}

export function isHtmlInsteadOfData(response) {
  const type = String(response?.headers?.["content-type"] || response?.headers?.get?.("content-type") || "");
  const asked = response?.config?.responseType;
  if (asked === "blob" || asked === "arraybuffer" || asked === "text" || asked === "stream") return false;
  return typeof response?.data === "string" && /text\/html/i.test(type);
}

/* ── Cache helpers ───────────────────────────────────────────── */
export function invalidateCache(prefix) {
  for (const key of cache.keys()) {
    // Match by prefix OR by substring (cache keys are wsId|/path?params)
    if (!prefix || key.startsWith(prefix) || key.includes(prefix)) cache.delete(key);
  }
}

export function clearAllCache() {
  cache.clear();
}

export default client;

/* ── Response shape helpers ──────────────────────────────────── */

/**
 * Extracts a plain array from any API response shape:
 *   - PagedResponse: { data: [], page, totalElements, ... }
 *   - Direct array:  []
 *   - Wrapped:       { data: [] }
 */
export function unwrapList(response) {
  const d = response?.data;
  if (!d) return [];
  if (Array.isArray(d)) return d;              // already an array
  if (Array.isArray(d.data)) return d.data;    // PagedResponse shape
  if (Array.isArray(d.content)) return d.content; // Spring Page shape
  return [];
}

/**
 * Extracts pagination metadata from a PagedResponse.
 */
export function unwrapPaged(response) {
  const d = response?.data;
  if (!d) return { data: [], page: 0, totalPages: 0, totalElements: 0, hasNext: false };
  return {
    data:          Array.isArray(d.data) ? d.data : [],
    page:          d.page          ?? 0,
    totalPages:    d.totalPages    ?? 0,
    totalElements: d.totalElements ?? 0,
    hasNext:       d.hasNext       ?? false,
  };
}
