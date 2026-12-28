/**
 * Some browsers refuse page storage altogether (blocked site data, a company policy, a private window, an embedded or picture-in-picture
 * window) or run out of room, and then even *reading* `sessionStorage` throws. The sign-in code reads storage while the app loads, so one such
 * machine used to see a white page. This file runs before anything else and, only where storage is unusable, puts an in-memory copy in its
 * place: the app then works for that tab (the person has to sign in again in a new tab), instead of not starting at all.
 */
function memoryStorage() {
  const data = new Map();
  return {
    get length() { return data.size; },
    key: (i) => [...data.keys()][i] ?? null,
    getItem: (k) => (data.has(String(k)) ? data.get(String(k)) : null),
    setItem: (k, v) => { data.set(String(k), String(v)); },
    removeItem: (k) => { data.delete(String(k)); },
    clear: () => { data.clear(); },
    __memory: true,
  };
}

/** A storage object that works when the real one does, and keeps the value in memory when a write is refused (full, or blocked). */
function guarded(real) {
  const spill = new Map();
  const wrapper = {
    get length() { try { return real.length; } catch { return spill.size; } },
    key: (i) => { try { return real.key(i); } catch { return [...spill.keys()][i] ?? null; } },
    getItem: (k) => { try { const v = real.getItem(k); if (v !== null) return v; } catch { /* fall through to memory */ } return spill.has(String(k)) ? spill.get(String(k)) : null; },
    setItem: (k, v) => { try { real.setItem(k, v); spill.delete(String(k)); } catch { spill.set(String(k), String(v)); } },
    removeItem: (k) => { try { real.removeItem(k); } catch { /* blocked */ } spill.delete(String(k)); },
    clear: () => { try { real.clear(); } catch { /* blocked */ } spill.clear(); },
  };
  // Object.keys(sessionStorage) is how the app finds its tab-keyed entries, so the wrapper lists the real keys too.
  return new Proxy(wrapper, {
    ownKeys: () => { const keys = new Set(spill.keys()); try { for (let i = 0; i < real.length; i += 1) keys.add(real.key(i)); } catch { /* blocked */ } return [...keys]; },
    getOwnPropertyDescriptor: (t, p) => (typeof p === "string" && !(p in t) ? { enumerable: true, configurable: true, value: wrapper.getItem(p) } : Reflect.getOwnPropertyDescriptor(t, p)),
    get: (t, p, r) => (p in t ? Reflect.get(t, p, r) : typeof p === "string" ? wrapper.getItem(p) : undefined),
  });
}

function usable(name) {
  try {
    const s = window[name];
    if (!s) return false;
    const probe = "__prowosma_probe__";
    s.setItem(probe, "1"); s.removeItem(probe);
    return true;
  } catch { return false; }
}

/** Makes sure `sessionStorage` and `localStorage` can be used without ever throwing. Safe to call more than once. */
export function installSafeStorage(target = typeof window === "undefined" ? undefined : window) {
  if (!target) return [];
  const fixed = [];
  for (const name of ["sessionStorage", "localStorage"]) {
    let replacement = null;
    let reachable = true;
    try { void target[name]; } catch { reachable = false; }
    if (!reachable) replacement = memoryStorage();
    else if (target[name] && !target[name].__guarded && !target[name].__memory) {
      try { const probe = "__prowosma_probe__"; target[name].setItem(probe, "1"); target[name].removeItem(probe); replacement = null; }
      catch { replacement = guarded(target[name]); }
    }
    if (replacement) {
      try { Object.defineProperty(target, name, { value: replacement, configurable: true, writable: true }); fixed.push(name); } catch { /* cannot replace on this browser */ }
    }
  }
  return fixed;
}

export const storageIsUsable = usable;
installSafeStorage();
