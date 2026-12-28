/**
 * Small gaps in older or locked-down browsers, closed once at start-up so that no page needs to know about them.
 * Each one is added only when the browser lacks it. Nothing here changes a browser that already has the feature.
 */
const define = (obj, name, value) => { if (obj && typeof obj[name] !== "function") { try { Object.defineProperty(obj, name, { value, configurable: true, writable: true }); } catch { /* frozen */ } } };

export function installCompat(g = typeof globalThis === "undefined" ? window : globalThis) {
  // Arrays
  define(g.Array?.prototype, "at", function at(i) { const n = Math.trunc(i) || 0; const k = n < 0 ? this.length + n : n; return k < 0 || k >= this.length ? undefined : this[k]; });
  define(g.Array?.prototype, "findLast", function findLast(fn, t) { for (let i = this.length - 1; i >= 0; i -= 1) if (fn.call(t, this[i], i, this)) return this[i]; return undefined; });
  define(g.Array?.prototype, "findLastIndex", function findLastIndex(fn, t) { for (let i = this.length - 1; i >= 0; i -= 1) if (fn.call(t, this[i], i, this)) return i; return -1; });
  define(g.Array?.prototype, "toSorted", function toSorted(fn) { return [...this].sort(fn); });
  define(g.Array?.prototype, "toReversed", function toReversed() { return [...this].reverse(); });
  define(g.String?.prototype, "at", function at(i) { const n = Math.trunc(i) || 0; const k = n < 0 ? this.length + n : n; return k < 0 || k >= this.length ? undefined : this.charAt(k); });
  define(g.String?.prototype, "replaceAll", function replaceAll(a, b) { return a instanceof RegExp ? this.replace(a, b) : this.split(String(a)).join(typeof b === "function" ? b(String(a)) : String(b)); });
  define(g.Object, "hasOwn", (o, k) => Object.prototype.hasOwnProperty.call(o, k));
  define(g.Object, "fromEntries", (it) => { const o = {}; for (const [k, v] of it) o[k] = v; return o; });
  // Promises, cloning, ids, timeouts
  define(g.Promise, "withResolvers", function withResolvers() { let resolve, reject; const promise = new Promise((a, b) => { resolve = a; reject = b; }); return { promise, resolve, reject }; });
  define(g, "structuredClone", (v) => JSON.parse(JSON.stringify(v)));
  define(g, "queueMicrotask", (fn) => Promise.resolve().then(fn));
  if (g.AbortSignal && typeof g.AbortSignal.timeout !== "function") {
    try { g.AbortSignal.timeout = (ms) => { const c = new AbortController(); setTimeout(() => c.abort(new DOMException("The operation timed out.", "TimeoutError")), ms); return c.signal; }; } catch { /* locked */ }
  }
  // crypto.randomUUID exists only on secure (https) pages; the app is sometimes opened over plain http inside a company network.
  try {
    if (g.crypto && typeof g.crypto.randomUUID !== "function") {
      const rnd = (n) => { const a = new Uint8Array(n); (g.crypto.getRandomValues ? g.crypto.getRandomValues(a) : a.forEach((_, i) => { a[i] = Math.floor(Math.random() * 256); })); return a; };
      g.crypto.randomUUID = () => { const b = rnd(16); b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80; const h = [...b].map((x) => x.toString(16).padStart(2, "0")).join(""); return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`; };
    }
  } catch { /* read-only crypto */ }
  installLocaleFallback(g);
}

/**
 * A browser whose language list is damaged (or set to a tag it can't format) throws "RangeError: Incorrect locale information provided" from
 * every date or number formatted for the person's language, and the page that shows a date crashes. Test once; if it throws, format in
 * English from then on.
 */
export function installLocaleFallback(g = globalThis) {
  const broken = () => { try { new Date(0).toLocaleString([], { dateStyle: "medium", timeStyle: "short" }); new Intl.NumberFormat([], { style: "currency", currency: "USD" }).format(1); new Intl.DateTimeFormat().resolvedOptions(); return false; } catch { return true; } };
  if (!broken()) return false;
  const wrap = (proto, name) => {
    const original = proto?.[name];
    if (typeof original !== "function") return;
    try { Object.defineProperty(proto, name, { configurable: true, writable: true, value: function (loc, opts) { try { return original.call(this, loc, opts); } catch { try { return original.call(this, "en-US", opts); } catch { return String(this); } } } }); } catch { /* locked */ }
  };
  ["toLocaleString", "toLocaleDateString", "toLocaleTimeString"].forEach((n) => { wrap(g.Date?.prototype, n); });
  wrap(g.Number?.prototype, "toLocaleString");
  return true;
}
