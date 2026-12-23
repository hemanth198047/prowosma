// Personal display preferences (this browser) and regional formatting. Workspace-wide defaults come from /api/prefs and are passed in as `region`.
const KEY = "prowosma_prefs";
const DEFAULTS = { density: "comfortable", favorites: [], recents: [] };
export function loadPrefs() { try { return { ...DEFAULTS, ...JSON.parse(localStorage.getItem(KEY) || "{}") }; } catch { return { ...DEFAULTS }; } }
export function savePrefs(p) { try { localStorage.setItem(KEY, JSON.stringify(p)); } catch { /* storage unavailable */ } window.dispatchEvent(new Event("prowosma-prefs")); }
export function applyPrefs() { document.documentElement.dataset.density = loadPrefs().density === "compact" ? "compact" : "comfortable"; }
export function setDensity(density) { savePrefs({ ...loadPrefs(), density }); applyPrefs(); }
export function toggleFavorite(path, label) { const p = loadPrefs(); const has = p.favorites.some((f) => f.path === path); savePrefs({ ...p, favorites: has ? p.favorites.filter((f) => f.path !== path) : [...p.favorites, { path, label }].slice(0, 30) }); }
export function recordVisit(path, label) { if (!path || path === "/login") return; const p = loadPrefs(); const next = [{ path, label: label || path, at: Date.now() }, ...p.recents.filter((r) => r.path !== path)].slice(0, 12); try { localStorage.setItem(KEY, JSON.stringify({ ...p, recents: next })); } catch { /* storage unavailable */ } }

// ── Regional formatting. numberSystem INDIAN groups as 12,34,567; INTERNATIONAL as 1,234,567. ──
const DEFAULT_REGION = { currency: "INR", timezone: "Asia/Kolkata", numberSystem: "INDIAN", fyStartMonth: 4, timeFormat: "12", defaultLocale: "en" };
const nfLocale = (r, lang) => (r.numberSystem === "INDIAN" ? "en-IN" : (lang || "en"));
export function formatNumber(n, region = DEFAULT_REGION, opts = {}) { if (n == null || n === "" || Number.isNaN(Number(n))) return ""; return new Intl.NumberFormat(nfLocale(region), { maximumFractionDigits: 2, ...opts }).format(Number(n)); }
export function formatMoney(n, region = DEFAULT_REGION, currency) { if (n == null || n === "" || Number.isNaN(Number(n))) return ""; return new Intl.NumberFormat(nfLocale(region), { style: "currency", currency: currency || region.currency || "INR" }).format(Number(n)); }
export function formatDateTime(v, region = DEFAULT_REGION, lang) { if (!v) return ""; const d = v instanceof Date ? v : new Date(v); if (Number.isNaN(d.getTime())) return ""; return new Intl.DateTimeFormat(lang || region.defaultLocale || "en", { timeZone: region.timezone, dateStyle: "medium", timeStyle: "short", hour12: region.timeFormat !== "24" }).format(d); }
export function formatDate(v, region = DEFAULT_REGION, lang) { if (!v) return ""; const d = typeof v === "string" && /^\d{4}-\d{2}-\d{2}$/.test(v) ? new Date(v + "T00:00:00") : new Date(v); if (Number.isNaN(d.getTime())) return ""; return new Intl.DateTimeFormat(lang || region.defaultLocale || "en", { dateStyle: "medium" }).format(d); }
/** Financial year containing `date`, for a year that starts in `startMonth` (1-12). Returns { label, start, end } as ISO dates, e.g. FY 2026-27 for April starts. */
export function financialYear(date = new Date(), startMonth = 4) { const d = new Date(date); const y = d.getMonth() + 1 >= startMonth ? d.getFullYear() : d.getFullYear() - 1; const pad = (n) => String(n).padStart(2, "0"); const start = `${y}-${pad(startMonth)}-01`; const endY = startMonth === 1 ? y : y + 1; const endDate = new Date(Date.UTC(endY, startMonth - 1, 0)); const end = `${endDate.getUTCFullYear()}-${pad(endDate.getUTCMonth() + 1)}-${pad(endDate.getUTCDate())}`; return { label: startMonth === 1 ? `${y}` : `${y}-${String((y + 1) % 100).padStart(2, "0")}`, start, end }; }
export const DEFAULT_REGION_SETTINGS = DEFAULT_REGION;
