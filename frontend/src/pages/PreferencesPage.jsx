import { useEffect, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { useTranslation } from "react-i18next";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import LanguageSwitcher from "../components/LanguageSwitcher";
import { SUPPORTED_LANGUAGES } from "../i18n";
import * as api from "../api/ops";
import TranslationReview from "./TranslationReview";
import { financialYear, formatDateTime, formatMoney, formatNumber, loadPrefs, recordVisit, savePrefs, setDensity, toggleFavorite } from "../utils/prefs";

/** Records every page visited, for the recent-pages list. Mounted once near the top of the app. */
export function RouteTracker() {
  const loc = useLocation();
  useEffect(() => { recordVisit(loc.pathname, document.title && document.title !== "Prowosma" ? document.title : loc.pathname); }, [loc.pathname]);
  return null;
}

/** Personal preferences (this browser) and workspace regional settings. Voice and scanning use the browser's own features and have not been tested on devices. */
export default function PreferencesPage() {
  const { t } = useTranslation();
  const [tab, setTab] = useState("me");
  const [state, reload] = usePage(async () => ({ me: await api.pxMe(), settings: await api.pxSettings() }));
  return (
    <Gate state={state} name="Preferences" flag="prefs" onRetry={reload}>{({ me, settings }) => (
      <div className="acc-page">
        <PageHeader title={t("prefs.title")} description="How the product looks and reads for you, and the regional settings for your workspace. Translations are first drafts that a native speaker should review." />
        <Tabs tabs={[["me", t("prefs.appearance")], ["region", "Regional"], ["pages", "Favourites and recent"], ["text", "Translations"], ["device", "Device tools"]]} value={tab} onChange={setTab} />
        {tab === "me" && <Appearance />}
        {tab === "region" && <Region manager={me.manager} settings={settings} reload={reload} />}
        {tab === "pages" && <Pages />}
        {tab === "text" && <Texts manager={me.manager} />}
        {tab === "device" && <Device />}
      </div>
    )}</Gate>
  );
}

function Appearance() {
  const { t } = useTranslation();
  const [p, setP] = useState(loadPrefs());
  const [full, setFull] = useState(!!document.fullscreenElement);
  useEffect(() => { const f = () => setFull(!!document.fullscreenElement); document.addEventListener("fullscreenchange", f); return () => document.removeEventListener("fullscreenchange", f); }, []);
  return (
    <div>
      <p><strong>{t("prefs.density")}</strong> <label><input type="radio" name="dens" checked={p.density === "comfortable"} onChange={() => { setDensity("comfortable"); setP(loadPrefs()); }} /> {t("prefs.comfortable")}</label> <label><input type="radio" name="dens" checked={p.density === "compact"} onChange={() => { setDensity("compact"); setP(loadPrefs()); }} /> {t("prefs.compact")}</label></p>
      <p><strong>{t("prefs.language")}</strong> <LanguageSwitcher /> <span>({SUPPORTED_LANGUAGES.length} available)</span></p>
      <p>{t("prefs.theme")}: use the theme switch in the top bar.</p>
      <p><button type="button" className="btn btn-secondary" onClick={() => (document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen?.())}>{t("prefs.fullscreen")}: {full ? "on" : "off"}</button></p>
    </div>
  );
}

function Region({ manager, settings, reload }) {
  const [run, busy] = useRun(reload);
  const fy = financialYear(new Date(), settings.fyStartMonth);
  return (
    <div>
      <Kv data={{ "Number sample": formatNumber(1234567.5, settings), "Money sample": formatMoney(1234567.5, settings), "Now": formatDateTime(new Date(), settings), "Financial year now": `FY ${fy.label} (${fy.start} to ${fy.end})` }} />
      {manager ? <Form title="Workspace regional settings" initial={{ ...settings, fyStartMonth: String(settings.fyStartMonth) }} fields={[{ k: "defaultLocale", label: "Default language", type: "select", options: SUPPORTED_LANGUAGES.map((l) => [l.code, l.label]) }, { k: "currency", label: "Currency code", req: true }, { k: "timezone", label: "Time zone (e.g. Asia/Kolkata)", req: true }, { k: "numberSystem", label: "Numbers", type: "select", options: [["INDIAN", "Indian (12,34,567)"], ["INTERNATIONAL", "International (1,234,567)"]] }, { k: "fyStartMonth", label: "Financial year starts in month (1-12)", type: "number", req: true }, { k: "timeFormat", label: "Clock", type: "select", options: [["12", "12 hour"], ["24", "24 hour"]] }, { k: "dateFormat", label: "Date order", type: "select", options: [["DD/MM/YYYY", "DD/MM/YYYY"], ["MM/DD/YYYY", "MM/DD/YYYY"], ["YYYY-MM-DD", "YYYY-MM-DD"]] }, { k: "weekStart", label: "Week starts", type: "select", options: ["MONDAY", "SUNDAY", "SATURDAY"].map((x) => [x, x]) }]} submit="Save" resetOnOk={false} busy={busy} onSubmit={(b) => run(() => api.pxSave(b), "Saved.")} /> : <p>Only managers can change these.</p>}
      <p>These settings drive the shared number, money, date and financial-year formatting used by screens that adopt it. Tax rules, payroll rules and invoice templates by country are not part of this.</p>
    </div>
  );
}

function Pages() {
  const [p, setP] = useState(loadPrefs());
  useEffect(() => { const f = () => setP(loadPrefs()); window.addEventListener("prowosma-prefs", f); return () => window.removeEventListener("prowosma-prefs", f); }, []);
  const fav = new Set(p.favorites.map((f) => f.path));
  return (
    <div>
      <Table title="Favourites" rows={p.favorites.map((f) => ({ ...f, id: f.path }))} cols={[["label", "Page"], ["path", "Path"]]} actions={(f) => <><Link className="btn btn-secondary" to={f.path}>Open</Link> <button type="button" className="btn btn-secondary" onClick={() => toggleFavorite(f.path, f.label)}>Remove</button></>} empty="Pin pages from the recent list." />
      <Table title="Recently visited" rows={p.recents.map((r) => ({ ...r, id: r.path }))} cols={[["label", "Page"], ["path", "Path"]]} actions={(r) => <><Link className="btn btn-secondary" to={r.path}>Open</Link> <button type="button" className="btn btn-secondary" onClick={() => toggleFavorite(r.path, r.label)}>{fav.has(r.path) ? "Unpin" : "Pin"}</button></>} />
      <p>Kept in this browser only. Showing them in the sidebar is not built yet.</p>
    </div>
  );
}

function Texts({ manager }) {
  const [lang, setLang] = useState("hi");
  const [s, reload] = usePage(() => api.pxBundle(lang), [lang]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      <p>Workspace wording overrides for a language. They are stored and can be listed here; screens use them only where a screen has been changed to read them, which is not yet the case for most screens.</p>
      <label>Language <select value={lang} onChange={(e) => setLang(e.target.value)}>{SUPPORTED_LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}</select></label>
      {manager && <Form title="Set a wording" fields={[{ k: "key", label: "Key (e.g. prefs.title)", req: true }, { k: "value", label: "Text", req: true }]} submit="Save" busy={busy} onSubmit={(b) => run(() => api.pxSetText(lang, b.key, b.value), "Saved.")} />}
      <Table rows={Object.entries(s.data || {}).map(([key, value]) => ({ id: key, key, value }))} cols={[["key", "Key"], ["value", "Text"]]} actions={(r) => manager ? <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pxClearText(lang, r.key), "Removed.")}>Remove</button> : null} />
      {lang !== "en" && <TranslationReview lang={lang} manager={manager} onChanged={reload} />}
    </div>
  );
}

function Device() {
  const [code, setCode] = useState("");
  const [heard, setHeard] = useState("");
  const [msg, setMsg] = useState("");
  const scan = async () => {
    setMsg(""); if (!("BarcodeDetector" in window)) { setMsg("This browser can't read barcodes. Type the code instead."); return; }
    let stream; try { stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } }); } catch { setMsg("Camera permission was refused or no camera was found."); return; }
    const video = document.createElement("video"); video.srcObject = stream; await video.play(); const det = new window.BarcodeDetector(); const until = Date.now() + 15000;
    const tick = async () => { try { const r = await det.detect(video); if (r.length) { setCode(r[0].rawValue); stop(); return; } } catch { /* try again */ } if (Date.now() < until) requestAnimationFrame(tick); else { stop(); setMsg("Nothing was read in 15 seconds."); } };
    const stop = () => stream.getTracks().forEach((t) => t.stop()); tick();
  };
  const listen = () => { const R = window.SpeechRecognition || window.webkitSpeechRecognition; if (!R) { setMsg("This browser has no speech input."); return; } const r = new R(); r.lang = document.documentElement.lang || "en"; r.onresult = (e) => setHeard(e.results[0][0].transcript); r.onerror = () => setMsg("Speech input failed."); r.start(); };
  return (
    <div>
      <p>These use your browser's own camera and speech features. They have not been tested on real phones or tablets, and results depend on the browser.</p>
      <p><button type="button" className="btn btn-secondary" onClick={scan}>Scan a barcode or QR code</button> {code && <strong>{code}</strong>}</p>
      <p><button type="button" className="btn btn-secondary" onClick={listen}>Speak</button> {heard && <em>{heard}</em>}</p>
      <p>Install: use your browser's "Install app" or "Add to home screen" option. {navigator.onLine ? "You are online." : "You are offline."}</p>
      {msg && <p role="alert">{msg}</p>}
    </div>
  );
}
