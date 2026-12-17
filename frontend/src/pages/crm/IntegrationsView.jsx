import { useCallback, useEffect, useState } from "react";
import { createWebhook, deleteWebhook, getWebhookDeliveries, getWebhooks, rotateWebhookSecret, testWebhook, updateWebhook } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const EVENTS = { LEAD_CREATED: "A lead is created", DEAL_CREATED: "A deal is created", DEAL_STAGE_CHANGED: "A deal changes stage", TICKET_CREATED: "A ticket is created" };

/** Outbound webhooks: where CRM events are sent, the secret (shown once), and what happened to recent deliveries. */
export default function IntegrationsView() {
  const { show } = useToast();
  const [hooks, setHooks] = useState(null);
  const [deliveries, setDeliveries] = useState([]);
  const [error, setError] = useState("");
  const [secret, setSecret] = useState(null);
  const [testNote, setTestNote] = useState(null);
  const [adding, setAdding] = useState(false);
  const load = useCallback(() => Promise.all([getWebhooks(), getWebhookDeliveries()]).then(([h, d]) => { setHooks(h); setDeliveries(d); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't load webhooks."))), []);
  useEffect(() => { load(); }, [load]);
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!hooks) return <p role="status">Loading…</p>;

  const act = (fn, ok) => fn().then((r) => { show(ok, "success"); load(); return r; }).catch((e) => show(apiErrorMessage(e, "That didn't work."), "error"));
  const test = (h) => testWebhook(h.id).then((d) => { setTestNote({ ok: d.status === "DELIVERED", text: d.status === "DELIVERED" ? `${h.name}: test delivered.` : `${h.name}: test ${d.status.toLowerCase()}: ${d.message}` }); load(); }).catch((e) => setTestNote({ ok: false, text: apiErrorMessage(e, "The test didn't run.") }));

  return (
    <>
    <section aria-label="Connector status">
      <h3>Other connections</h3>
      <ul>
        <li><strong>E-mail:</strong> quotes and ticket replies are sent through the e-mail service Prowosma already uses. If it isn't set up for your workspace, sending fails with a clear message and nothing is marked as sent.</li>
        <li><strong>Calendar and accounting files:</strong> download them from the Data tab. They are files, not live syncs.</li>
        <li><strong>Quote acceptance link:</strong> a customer can accept or decline from a link without an account. It records name, time and a fingerprint of the quote. It is a simple acceptance, not a certified e-signature.</li>
        <li><strong>Google Calendar:</strong> uses the Google account you connected for the AI Meeting Assistant. From the Data tab you can add your upcoming planned follow-ups to your own calendar, once each; nothing is read back and no one is invited.</li>
        <li><strong>Outlook, accounting systems (for example Xero) and e-signature providers (for example DocuSign):</strong> not connected. Each needs an account and credentials from that provider, and none has been built or tested.</li>
      </ul>
    </section>
    <section aria-label="Webhooks">
      <div className="crm-toolbar"><button type="button" className="btn-primary" onClick={() => setAdding(true)}>Add webhook</button></div>
      <p className="crm-muted">Each event is sent once as signed JSON to an https address you control. Requests carry an X-Prowosma-Signature header: sha256 of "timestamp.body" with your secret. Only ids and a few non-personal fields are sent, never email addresses or phone numbers. A webhook that fails 10 times in a row is switched off.</p>
      {testNote && <p role={testNote.ok ? "status" : "alert"} className={testNote.ok ? undefined : "crm-error"}>{testNote.text}</p>}
      {secret && <div role="alert" className="crm-secret"><p><strong>Copy this secret now. It won't be shown again.</strong></p><code>{secret}</code> <button type="button" className="btn-secondary" onClick={() => setSecret(null)}>I've copied it</button></div>}
      {adding && <HookForm onClose={() => setAdding(false)} onCreated={(r) => { setAdding(false); setSecret(r.secret); load(); }} />}
      {hooks.length === 0 && !adding && <div className="empty-state"><h2>No webhooks yet</h2><p>Add one to send new leads or stage changes to another system.</p></div>}
      <ul className="crm-timeline">
        {hooks.map((h) => (
          <li key={h.id}>
            <strong>{h.name}</strong> <span className="crm-muted">{h.enabled ? "On" : "Off"} · {h.url}</span>
            <p>{h.events.map((e) => EVENTS[e]).join(", ")}. {h.lastDeliveryAt ? `Last: ${h.lastStatus?.toLowerCase()} on ${new Date(h.lastDeliveryAt).toLocaleString()}.` : "Nothing sent yet."}{!h.enabled && h.consecutiveFailures >= 10 && " Switched off after repeated failures."}</p>
            <button type="button" className="btn-secondary" onClick={() => test(h)}>Send test</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => act(() => updateWebhook(h.id, { enabled: !h.enabled }), h.enabled ? "Turned off" : "Turned on")}>{h.enabled ? "Turn off" : "Turn on"}</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => rotateWebhookSecret(h.id).then((r) => { setSecret(r.secret); load(); }).catch((e) => show(apiErrorMessage(e, "Couldn't change the secret."), "error"))}>New secret</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => act(() => deleteWebhook(h.id), "Removed")}>Remove</button>
          </li>
        ))}
      </ul>
      <h3>Recent deliveries</h3>
      {deliveries.length === 0 ? <p className="crm-muted">Nothing has been sent yet.</p> : (
        <table className="crm-table">
          <thead><tr><th scope="col">When</th><th scope="col">Event</th><th scope="col">Result</th><th scope="col">Detail</th></tr></thead>
          <tbody>{deliveries.map((d) => <tr key={d.id}><td>{new Date(d.at).toLocaleString()}</td><td>{d.event}</td><td>{d.status}{d.httpStatus ? ` (${d.httpStatus})` : ""}</td><td>{d.message}</td></tr>)}</tbody>
        </table>
      )}
    </section>
    </>
  );
}

function HookForm({ onClose, onCreated }) {
  const [name, setName] = useState("");
  const [url, setUrl] = useState("https://");
  const [events, setEvents] = useState(["LEAD_CREATED"]);
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const toggle = (e) => setEvents(events.includes(e) ? events.filter((x) => x !== e) : [...events, e]);
  const submit = async (ev) => {
    ev.preventDefault(); setSaving(true); setError("");
    try { onCreated(await createWebhook({ name: name.trim(), url: url.trim(), events })); } catch (err) { setError(apiErrorMessage(err, "Couldn't add the webhook.")); } finally { setSaving(false); }
  };
  return (
    <form onSubmit={submit} aria-label="Add webhook">
      <label className="crm-field"><span>Name</span><input value={name} onChange={(e) => setName(e.target.value)} required /></label>
      <label className="crm-field"><span>Address (https)</span><input type="url" value={url} onChange={(e) => setUrl(e.target.value)} required /></label>
      <fieldset><legend>Send me</legend>{Object.entries(EVENTS).map(([k, v]) => <label key={k}><input type="checkbox" checked={events.includes(k)} onChange={() => toggle(k)} /> {v}</label>)}</fieldset>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <button type="submit" className="btn-primary" disabled={saving || !events.length}>{saving ? "Adding…" : "Add"}</button>{" "}
      <button type="button" className="btn-secondary" onClick={onClose}>Cancel</button>
    </form>
  );
}
