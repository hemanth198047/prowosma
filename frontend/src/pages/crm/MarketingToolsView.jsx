import { useCallback, useEffect, useState } from "react";
import { mktCalendar, mktDeleteForm, mktDeleteList, mktExport, mktForms, mktLists, mktPreview, mktRoi, mktSaveForm, mktSaveList, mktSuppress, mktSuppressions, mktUnsuppress, mktUtm } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { saveBlob } from "./download";
import JourneysTab from "./JourneysTab";
import EmailingTab from "./EmailingTab";

const TABS = [["lists", "Lists and segments"], ["forms", "Lead forms and pages"], ["journeys", "Journeys"], ["sending", "E-mail and messages"], ["suppress", "Suppression"], ["utm", "UTM links"], ["roi", "Calendar and ROI"]];

export default function MarketingToolsView() {
  const [tab, setTab] = useState("lists");
  return (
    <div className="crm-page" style={{ display: "grid", gap: 16 }}>
      <p className="crm-muted">Lists include only people who agreed to marketing and haven't opted out. You can export them, or send from the E-mail and messages tab.</p>
      <div role="tablist">{TABS.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn" : "btn-secondary"} onClick={() => setTab(k)} style={{ marginRight: 6 }}>{l}</button>)}</div>
      {tab === "lists" && <Lists />}{tab === "forms" && <Forms />}{tab === "journeys" && <JourneysTab />}{tab === "sending" && <EmailingTab />}{tab === "suppress" && <Suppress />}{tab === "utm" && <Utm />}{tab === "roi" && <Roi />}
    </div>
  );
}

/** The text shown above the form when it is used as a landing page. Plain text only. */
function PageContent({ form, onSave }) {
  const [p, setP] = useState({ pageHeadline: form.pageHeadline || "", pageBody: form.pageBody || "", buttonText: form.buttonText || "" });
  return (
    <details>
      <summary>Landing page text for {form.name}</summary>
      <form style={{ display: "grid", gap: 6, maxWidth: 520 }} onSubmit={(e) => { e.preventDefault(); onSave({ ...p, source: p.pageHeadline || p.pageBody ? "LANDING_PAGE" : "WEBSITE_FORM" }); }}>
        <input aria-label={`Headline for ${form.name}`} placeholder="Headline" maxLength={120} value={p.pageHeadline} onChange={(e) => setP({ ...p, pageHeadline: e.target.value })} />
        <textarea aria-label={`Page text for ${form.name}`} rows={4} maxLength={3000} placeholder="Page text. A blank line starts a new paragraph. Plain text only." value={p.pageBody} onChange={(e) => setP({ ...p, pageBody: e.target.value })} />
        <input aria-label={`Button text for ${form.name}`} placeholder="Button text (default: Send)" maxLength={40} value={p.buttonText} onChange={(e) => setP({ ...p, buttonText: e.target.value })} />
        <button className="btn-secondary">Save page text</button>
      </form>
    </details>
  );
}

function useLoad(fn) {
  const { show } = useToast();
  const [data, setData] = useState(null);
  const load = useCallback(() => fn().then(setData).catch((e) => { setData([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  return [data, load, show];
}

function Lists() {
  const [lists, load, show] = useLoad(mktLists);
  const [f, setF] = useState({ name: "", kind: "CONTACT", key: "lifecycleStage", value: "" });
  const [preview, setPreview] = useState({});
  const fields = f.kind === "CONTACT" ? ["lifecycleStage", "country", "tag"] : ["source", "country", "campaignId", "status", "tag"];
  const run = async (fn, ok) => { try { await fn(); if (ok) show(ok, "success"); load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  return (
    <section className="crm-panel">
      <h2>Lists and segments</h2>
      <form style={{ display: "flex", gap: 8, flexWrap: "wrap" }} onSubmit={(e) => { e.preventDefault(); run(() => mktSaveList(null, { name: f.name, kind: f.kind, mode: "DYNAMIC", criteria: { [f.key]: f.value } }), "Segment saved").then(() => setF({ ...f, name: "", value: "" })); }}>
        <input aria-label="Segment name" placeholder="Segment name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <select aria-label="Contacts or leads" value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value, key: e.target.value === "CONTACT" ? "lifecycleStage" : "source" })}><option value="CONTACT">Contacts</option><option value="LEAD">Leads</option></select>
        <select aria-label="Rule" value={f.key} onChange={(e) => setF({ ...f, key: e.target.value })}>{fields.map((x) => <option key={x}>{x}</option>)}</select>
        <input aria-label="Equals" placeholder="equals" value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })} />
        <button className="btn" disabled={!f.name.trim() || !f.value.trim()}>Add segment</button>
      </form>
      {!lists ? <p role="status">Loading…</p> : lists.length === 0 ? <p className="crm-muted">No lists yet.</p> : (
        <ul>{lists.map((l) => (
          <li key={l.id}><strong>{l.name}</strong> · {l.kind.toLowerCase()}s · {l.mode === "DYNAMIC" ? Object.entries(l.criteria).map(([k, v]) => `${k} = ${v}`).join(", ") : `${l.memberIds.length} fixed members`}{" "}
            <button type="button" className="btn-secondary" onClick={() => run(async () => setPreview({ ...preview, [l.id]: await mktPreview(l.id) }))}>Check</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => run(async () => saveBlob(await mktExport(l.id), `${l.name}.csv`))}>Export mailable people</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => run(() => mktDeleteList(l.id), "Deleted")}>Delete</button>
            {preview[l.id] && <div className="crm-muted">{preview[l.id].total} people · <strong>{preview[l.id].canMail} can be mailed</strong> · {preview[l.id].noConsent} without consent · {preview[l.id].unsubscribed + preview[l.id].suppressed} opted out or suppressed · {preview[l.id].noEmail} without an email{preview[l.id].partial ? " · partial count" : ""}</div>}
          </li>))}</ul>)}
    </section>
  );
}

function Forms() {
  const [forms, load, show] = useLoad(mktForms);
  const [f, setF] = useState({ name: "", ownerEmail: "", campaignId: "" });
  const run = async (fn, ok) => { try { await fn(); if (ok) show(ok, "success"); load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  return (
    <section className="crm-panel">
      <h2>Lead forms and landing pages</h2>
      <form style={{ display: "flex", gap: 8, flexWrap: "wrap" }} onSubmit={(e) => { e.preventDefault(); run(() => mktSaveForm(null, { name: f.name, ownerEmail: f.ownerEmail, campaignId: f.campaignId || undefined }), "Form created").then(() => setF({ name: "", ownerEmail: "", campaignId: "" })); }}>
        <input aria-label="Form name" placeholder="Form name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <input aria-label="Assign new leads to" type="email" placeholder="Assign leads to (email)" value={f.ownerEmail} onChange={(e) => setF({ ...f, ownerEmail: e.target.value })} />
        <input aria-label="Campaign id" placeholder="Campaign id (optional)" value={f.campaignId} onChange={(e) => setF({ ...f, campaignId: e.target.value })} />
        <button className="btn" disabled={!f.name.trim() || !f.ownerEmail.trim()}>Create form</button>
      </form>
      {!forms ? <p role="status">Loading…</p> : forms.length === 0 ? <p className="crm-muted">No forms yet.</p> : (
        <ul>{forms.map((x) => (
          <li key={x.id}><strong>{x.name}</strong> · {x.submissions} submissions · {x.views || 0} views · {x.enabled ? "on" : "off"}<br /><code>{`${window.location.origin}/lead-form/${x.id}`}</code>{" "}
            <button type="button" className="btn-secondary" onClick={() => run(() => mktSaveForm(x.id, { enabled: !x.enabled }))}>{x.enabled ? "Turn off" : "Turn on"}</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => run(() => mktDeleteForm(x.id), "Deleted")}>Delete</button>
            <PageContent form={x} onSave={(b) => run(() => mktSaveForm(x.id, b), "Page saved")} /></li>))}</ul>)}
      <p className="crm-muted">Add ?utm_source=…&amp;utm_medium=… to the form link and the lead remembers where it came from. People must tick the consent box, and the exact wording is saved with the lead.</p>
    </section>
  );
}

function Suppress() {
  const [rows, load, show] = useLoad(mktSuppressions);
  const [email, setEmail] = useState(""); const [reason, setReason] = useState("MANUAL");
  const run = async (fn) => { try { await fn(); load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  return (
    <section className="crm-panel">
      <h2>Suppression list</h2>
      <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); run(() => mktSuppress({ email, reason })).then(() => setEmail("")); }}>
        <input aria-label="Email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="Email address" />
        <select aria-label="Reason" value={reason} onChange={(e) => setReason(e.target.value)}>{["MANUAL", "BOUNCE", "COMPLAINT", "UNSUBSCRIBE"].map((r) => <option key={r}>{r}</option>)}</select>
        <button className="btn" disabled={!email}>Suppress</button>
      </form>
      {!rows ? <p role="status">Loading…</p> : rows.length === 0 ? <p className="crm-muted">Nobody is suppressed.</p> : (
        <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Email</th><th>Reason</th><th>How</th><th>When</th><th /></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.id}><td>{r.email}</td><td>{r.reason}</td><td>{r.source}</td><td>{new Date(r.at).toLocaleDateString()}</td><td><button type="button" className="btn-secondary" onClick={() => run(() => mktUnsuppress(r.email))}>Remove</button></td></tr>)}</tbody></table>)}
    </section>
  );
}

function Utm() {
  const { show } = useToast();
  const [f, setF] = useState({ url: "", source: "", medium: "", campaign: "", term: "", content: "" });
  const [out, setOut] = useState("");
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  return (
    <section className="crm-panel">
      <h2>UTM links</h2>
      <form style={{ display: "grid", gap: 8, maxWidth: 520 }} onSubmit={async (e) => { e.preventDefault(); try { setOut((await mktUtm(f)).url); } catch (x) { show(apiErrorMessage(x, "Couldn't build the link."), "error"); } }}>
        <input aria-label="Page address" placeholder="https://example.com/page" value={f.url} onChange={set("url")} />
        {["source", "medium", "campaign", "term", "content"].map((k) => <input key={k} aria-label={`utm ${k}`} placeholder={`utm_${k}${["term", "content"].includes(k) ? " (optional)" : ""}`} value={f[k]} onChange={set(k)} />)}
        <button className="btn" disabled={!f.url || !f.source || !f.medium || !f.campaign}>Build link</button>
      </form>
      {out && <p><code>{out}</code></p>}
    </section>
  );
}

function Roi() {
  const [cal, , show] = useLoad(() => mktCalendar({}));
  const [roi, setRoi] = useState(null);
  useEffect(() => { mktRoi().then(setRoi).catch((e) => show(apiErrorMessage(e, "Couldn't load ROI."), "error")); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  const money = (m) => Object.entries(m || {}).map(([c, v]) => `${c} ${v}`).join(", ") || "—";
  return (
    <section className="crm-panel">
      <h2>Campaign calendar (next three months)</h2>
      {!cal ? <p role="status">Loading…</p> : !cal.campaigns || cal.campaigns.length === 0 ? <p className="crm-muted">No campaigns in this period.</p> : (
        <><table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Campaign</th><th>Dates</th><th>Status</th><th>Budget</th><th>Spent</th></tr></thead>
          <tbody>{cal.campaigns.map((c) => <tr key={c.id}><td>{c.name}</td><td>{c.start} to {c.end}</td><td>{c.status}</td><td>{c.budget ?? "—"} {c.budget != null ? c.currency : ""}</td><td>{c.actualCost ?? "—"}</td></tr>)}</tbody></table>
          <p>Budget {money(cal.budgetByCurrency)} · spent {money(cal.actualByCurrency)}</p></>)}
      <h2>Return on campaigns</h2>
      {!roi ? <p role="status">Loading…</p> : (
        <>
          <p className="crm-muted">A lead counts for the campaign it first came through. ROI is shown only when cost and won deals are in the same currency.{roi.partial ? " Counts are partial: there are more records than can be read at once." : ""}</p>
          <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Campaign</th><th>Leads</th><th>Converted</th><th>Won</th><th>Cost per lead</th><th>ROI</th></tr></thead>
            <tbody>{roi.campaigns.map((c) => <tr key={c.id}><td>{c.name}</td><td>{c.leads}</td><td>{c.converted}</td><td>{money(c.wonByCurrency)}</td><td>{c.costPerLead ?? "—"}</td><td>{c.roiPercent != null ? `${c.roiPercent}%` : "—"}</td></tr>)}</tbody></table>
          <p>Leads by source: {Object.entries(roi.leadsBySource).map(([k, v]) => `${k} ${v}`).join(" · ") || "—"}</p>
          <p>By UTM source: {Object.entries(roi.leadsByUtmSource).map(([k, v]) => `${k} ${v}`).join(" · ") || "—"} · by medium: {Object.entries(roi.leadsByUtmMedium).map(([k, v]) => `${k} ${v}`).join(" · ") || "—"}</p>
        </>)}
    </section>
  );
}
