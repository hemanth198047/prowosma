import { describe, it, expect } from "vitest";
import { installSafeStorage } from "../../utils/safeStorage";
import { installLocaleFallback } from "../../utils/compat";

const fakeWindow = (parts) => { const w = {}; for (const [k, v] of Object.entries(parts)) Object.defineProperty(w, k, v); return w; };
const blocked = { configurable: true, get() { throw new DOMException("The operation is insecure.", "SecurityError"); } };

describe("storage that a browser refuses", () => {
  it("replaces a storage that throws on access with an in-memory one that works", () => {
    const w = fakeWindow({ sessionStorage: blocked, localStorage: blocked });
    expect(installSafeStorage(w)).toEqual(["sessionStorage", "localStorage"]);
    w.sessionStorage.setItem("a", "1");
    expect(w.sessionStorage.getItem("a")).toBe("1");
    expect(w.localStorage.getItem("nope")).toBeNull();
    w.sessionStorage.clear();
    expect(w.sessionStorage.length).toBe(0);
  });

  it("keeps a value in memory when the browser says storage is full, and still lists its keys", () => {
    const real = new Map();
    const full = { get length() { return real.size; }, key: (i) => [...real.keys()][i] ?? null, getItem: (k) => real.get(k) ?? null, removeItem: (k) => real.delete(k), clear: () => real.clear(),
      setItem(k, v) { if (k.startsWith("__prowosma_probe")) throw new DOMException("full", "QuotaExceededError"); if (k === "big") throw new DOMException("full", "QuotaExceededError"); real.set(k, v); } };
    const w = fakeWindow({ sessionStorage: { configurable: true, value: full }, localStorage: { configurable: true, value: full } });
    installSafeStorage(w);
    w.sessionStorage.setItem("big", "x"); w.sessionStorage.setItem("t__token", "abc");
    expect(w.sessionStorage.getItem("big")).toBe("x");
    expect(w.sessionStorage.getItem("t__token")).toBe("abc");
    expect(Object.keys(w.sessionStorage)).toEqual(expect.arrayContaining(["big", "t__token"]));
    w.sessionStorage.removeItem("big");
    expect(w.sessionStorage.getItem("big")).toBeNull();
  });

  it("leaves a working storage alone", () => {
    const store = new Map();
    const ok = { length: 0, key: () => null, getItem: (k) => store.get(k) ?? null, setItem: (k, v) => store.set(k, v), removeItem: (k) => store.delete(k), clear: () => store.clear() };
    const w = fakeWindow({ sessionStorage: { configurable: true, value: ok }, localStorage: { configurable: true, value: ok } });
    expect(installSafeStorage(w)).toEqual([]);
    expect(w.sessionStorage).toBe(ok);
  });
});

describe("a browser with a damaged language list", () => {
  it("falls back to English formatting instead of throwing", () => {
    const names = ["toLocaleString", "toLocaleDateString", "toLocaleTimeString"];
    const saved = Object.fromEntries(names.map((n) => [n, Date.prototype[n]]));
    try {
      for (const n of names) { const o = saved[n]; Date.prototype[n] = function (loc, opts) { if (loc !== "en-US") throw new RangeError("Incorrect locale information provided"); return o.call(this, "en-US", opts); }; }
      expect(() => new Date(0).toLocaleString([], { dateStyle: "medium" })).toThrow();
      expect(installLocaleFallback(globalThis)).toBe(true);
      expect(new Date(0).toLocaleString([], { dateStyle: "medium" })).toMatch(/1970/);
      expect(new Date(0).toLocaleDateString([], { day: "numeric", month: "short" })).toMatch(/Jan/);
    } finally { for (const n of names) Date.prototype[n] = saved[n]; }
  });
  it("does nothing on a healthy browser", () => { expect(installLocaleFallback(globalThis)).toBe(false); });
});
