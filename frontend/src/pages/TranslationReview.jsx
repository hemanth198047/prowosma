import { useState } from "react";
import i18n from "../i18n";
import { Form, Table, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

/** Flattens a nested language pack to { "prefs.title": "text" }. */
export function flatten(obj, prefix = "", out = {}) {
  for (const [k, v] of Object.entries(obj || {})) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v && typeof v === "object") flatten(v, key, out); else out[key] = String(v);
  }
  return out;
}

const STATE_TEXT = { NOT_CERTIFIED: "Not certified", CERTIFIED: "Certified by a native reviewer", LAPSED: "Certificate lapsed (a string changed since it was reviewed)" };

/** Native-language review of the shipped pack for one language. English is the source; a string missing here shows in English. Nothing is marked certified until a listed native reviewer has reviewed every string. */
const arr = (v) => (Array.isArray(v) ? v : []);

export default function TranslationReview({ lang = "hi", manager, onChanged }) {
  const [s, reload] = usePage(async () => ({ status: await api.pxI18nStatus(), list: await api.pxI18nItems(lang), reviewers: await api.pxI18nReviewers(lang), glossary: await api.pxI18nGlossary(lang) }), [lang]);
  const [run, busy] = useRun(() => { reload(); onChanged && onChanged(); });
  const [err, setErr] = useState("");
  const [sign, setSign] = useState({ name: "", confirm: false });
  const en = flatten(i18n.getResourceBundle("en", "translation"));
  const here = flatten(i18n.getResourceBundle(lang, "translation"));
  const missing = Object.keys(en).filter((k) => !(k in here));
  const status = s.data?.status && typeof s.data.status === "object" ? s.data.status[lang] : undefined;
  const canReview = !!s.data?.list?.canReview;
  const items = arr(s.data?.list?.items);
  const submit = () => run(() => api.pxI18nSubmit(lang, Object.keys(here).filter((k) => k in en).map((key) => ({ key, source: en[key], target: here[key] })), "MACHINE_DRAFT"), "Sent for review.");
  const decide = async (it, decision) => {
    setErr("");
    const body = { key: it.key, decision };
    if (decision === "CORRECT") { const c = window.prompt("Corrected text", it.target); if (!c) return; body.corrected = c; }
    if (decision === "REJECT") { const n = window.prompt("What is wrong?"); if (!n) return; body.note = n; }
    if (it.longText && decision !== "REJECT") body.uiChecked = window.confirm("This text is much longer than the English. Did you check that it fits on the screen?");
    try { await api.pxI18nDecide(lang, body); reload(); onChanged && onChanged(); }
    catch (e) {
      const d = e?.response?.data;
      if (d?.code === "GLOSSARY_MISMATCH" && window.confirm(`${d.message}\n\nApprove anyway?`)) {
        const n = window.prompt("Why isn't the glossary wording used?"); if (n) { try { await api.pxI18nDecide(lang, { ...body, overrideGlossary: true, note: n }); reload(); } catch (e2) { setErr(e2?.response?.data?.message || "Not saved."); } }
      } else setErr(d?.message || "Not saved.");
    }
  };
  const certify = () => { setErr(""); return run(() => api.pxI18nCertify(lang, { name: sign.name, confirmNativeReview: sign.confirm, keys: Object.keys(here).filter((k) => k in en) }), "Recorded."); };
  return (
    <section aria-label="Translation review" className="crm-panel">
      <h3>Native-language review</h3>
      <p>The shipped {lang} pack is a first draft. A native reviewer approves, corrects or rejects each string against the English text and the glossary. Strings that are missing or not reviewed still show in English or as the draft; nothing here proves the language is right, it records who reviewed it.</p>
      <p role="status">Status: <strong>{STATE_TEXT[status?.state] || "Not certified"}</strong>{status?.certifiedBy ? ` by ${status.certifiedBy}` : ""}. Strings in the pack: {Object.keys(here).length}. Missing (shown in English): {missing.length}. {Object.entries(status?.counts && typeof status.counts === "object" ? status.counts : {}).map(([k, v]) => `${k.toLowerCase().replace("_", " ")} ${v}`).join(", ")}</p>
      {err && <p role="alert">{err}</p>}
      {manager && <button className="btn" type="button" disabled={busy} onClick={submit}>Send the pack for review</button>}
      <Table title="Strings to review" rows={items.map((i) => ({ ...i, id: i.key, flags: [i.longText ? "long" : null, ...arr(i.glossary).map(() => "glossary")].filter(Boolean).join(", ") }))} cols={[["key", "Key"], ["source", "English"], ["target", "Translation"], ["status", "Status"], ["reviewer", "Reviewer"], ["flags", "Check"]]}
        actions={(i) => canReview && ["IN_REVIEW", "REJECTED"].includes(i.status) ? <>
          <button type="button" className="btn btn-secondary" onClick={() => decide(i, "APPROVE")}>Approve</button>
          <button type="button" className="btn btn-secondary" onClick={() => decide(i, "CORRECT")}>Correct</button>
          <button type="button" className="btn btn-secondary" onClick={() => decide(i, "REJECT")}>Reject</button></> : null} empty="Nothing sent for review yet." />
      <h4>Reviewers</h4>
      <Table rows={arr(s.data?.reviewers).map((r) => ({ ...r, id: r.email }))} cols={[["email", "Reviewer"], ["qualification", "Why they can review this language"]]} actions={(r) => manager ? <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pxI18nRemoveReviewer(lang, r.email), "Removed.")}>Remove</button> : null} empty="No native reviewer is listed yet." />
      {manager && <Form title="Add a native reviewer" fields={[{ k: "email", label: "E-mail", req: true }, { k: "qualification", label: "Qualification (native speaker, profession, experience)", req: true }]} submit="Add reviewer" busy={busy} onSubmit={(b) => run(() => api.pxI18nAddReviewer(lang, b), "Reviewer added.")} />}
      <h4>Glossary</h4>
      <Table rows={arr(s.data?.glossary).map((g) => ({ ...g, id: g.term }))} cols={[["term", "English term"], ["preferred", "Preferred wording"], ["note", "Note"]]} actions={(g) => manager ? <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pxI18nRemoveTerm(lang, g.term), "Removed.")}>Remove</button> : null} empty="No glossary terms yet." />
      {manager && <Form title="Add a glossary term" fields={[{ k: "term", label: "English term", req: true }, { k: "preferred", label: "Preferred wording", req: true }, { k: "note", label: "Note" }]} submit="Save term" busy={busy} onSubmit={(b) => run(() => api.pxI18nSaveTerm(lang, b), "Saved.")} />}
      {canReview && <div aria-label="Certify">
        <h4>Certify this language</h4>
        <p>Only after you, a native speaker, have reviewed every string in the pack. This records your name and the strings; it lapses if any string changes.</p>
        <label>Your name<input aria-label="Certifier name" value={sign.name} onChange={(e) => setSign({ ...sign, name: e.target.value })} /></label>
        <label><input type="checkbox" checked={sign.confirm} onChange={(e) => setSign({ ...sign, confirm: e.target.checked })} /> I reviewed every string as a native speaker</label>
        <button className="btn" type="button" disabled={busy || !sign.name || !sign.confirm} onClick={certify}>Record certification</button>
      </div>}
    </section>
  );
}
