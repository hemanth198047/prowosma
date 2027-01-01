import { useCallback, useEffect, useState } from "react";
import { emAudience, emBounce, emCancel, emDeleteSend, emDeleteTemplate, emGetSettings, emPause, emPreview, emResults, emResume, emSaveSend, emSaveSettings, emSaveTemplate, emSends, emStart, emTemplates, emTestSend } from "../../api/crmEmailing";
import { mktLists } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const BLOCKS = [["HEADING", "Heading"], ["TEXT", "Paragraph"], ["IMAGE", "Image"], ["BUTTON", "Button"], ["DIVIDER", "Divider"], ["SPACER", "Space"]];
const arr = (x) => (Array.isArray(x) ? x : []);
const obj = (x) => (x && typeof x === "object" && !Array.isArray(x) ? x : {});
const blankTpl = () => ({ id: null, name: "", subject: "", preheader: "", blocks: [{ type: "TEXT", text: "" }] });
const blankSend = () => ({ name: "", channel: "EMAIL", listId: "", variantA: "", variantB: "", body: "", testPercent: 20, waitHours: 4, metric: "OPEN" });

/** Sending: sender details and limits, the e-mail designer, sends with a confirmed recipient count, A/B tests, results and bounces. */
export default function EmailingTab() {
  const { show } = useToast();
  const [settings, setSettings] = useState({});
  const [templates, setTemplates] = useState([]);
  const [sends, setSends] = useState([]);
  const [lists, setLists] = useState([]);
  const [tpl, setTpl] = useState(blankTpl());
  const [send, setSend] = useState(blankSend());
  const [address, setAddress] = useState("");
  const [cap, setCap] = useState(500);
  const [preview, setPreview] = useState("");
  const [detail, setDetail] = useState({});
  const [bounce, setBounce] = useState({ email: "", kind: "HARD", reason: "" });
  const fail = (e, m) => show(apiErrorMessage(e, m), "error");

  const load = useCallback(async () => {
    try {
      const [s, t, x, l] = await Promise.all([emGetSettings(), emTemplates(), emSends(), mktLists().catch(() => [])]);
      const st = obj(s); setSettings(st); setAddress(st.postalAddress || ""); setCap(st.dailyCap || 500);
      setTemplates(arr(t)); setSends(arr(x)); setLists(arr(l));
    } catch (e) { fail(e, "Couldn't load sending."); }
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);

  const act = async (fn, ok) => { try { const r = await fn(); if (ok) show(typeof ok === "function" ? ok(r) : ok, "success"); load(); return r; } catch (e) { fail(e, "That didn't work."); } };

  const setBlock = (i, patch) => setTpl({ ...tpl, blocks: tpl.blocks.map((b, n) => (n === i ? { ...b, ...patch } : b)) });
  const saveTpl = async (e) => { e.preventDefault(); const r = await act(() => emSaveTemplate(tpl.id, { name: tpl.name, subject: tpl.subject, preheader: tpl.preheader, blocks: tpl.blocks }), "Template saved."); if (r) setTpl(blankTpl()); };
  const showPreview = async (id) => { try { const r = await emPreview(id); setPreview(String(obj(r).html || "")); } catch (e) { fail(e, "Couldn't preview."); } };
  const saveSettings = (e) => { e.preventDefault(); act(() => emSaveSettings({ postalAddress: address, dailyCap: Number(cap) }), "Sender details saved."); };

  const saveSend = async (e) => {
    e.preventDefault();
    const sms = send.channel !== "EMAIL";
    const variants = sms ? [{ body: send.body }] : [{ templateId: send.variantA }, ...(send.variantB ? [{ templateId: send.variantB }] : [])];
    const body = { name: send.name, channel: send.channel, listId: send.listId, variants };
    if (!sms && send.variantB) Object.assign(body, { testPercent: Number(send.testPercent), waitHours: Number(send.waitHours), metric: send.metric });
    const r = await act(() => emSaveSend(null, body), "Saved as a draft. Nothing has been sent.");
    if (r) setSend(blankSend());
  };
  const checkAudience = async (id) => { try { const a = await emAudience(id); setDetail((d) => ({ ...d, [id]: { ...obj(d[id]), audience: obj(a), confirm: "" } })); } catch (e) { fail(e, "Couldn't count the audience."); } };
  const start = (id) => { const d = obj(detail[id]); return act(() => emStart(id, Number(d.confirm)), "Sending has started. It goes out in small batches."); };
  const results = async (id) => { try { const r = await emResults(id); setDetail((d) => ({ ...d, [id]: { ...obj(d[id]), results: obj(r) } })); } catch (e) { fail(e, "Couldn't load results."); } };
  const report = async (e) => { e.preventDefault(); const r = await act(() => emBounce(bounce), (x) => (obj(x).suppressed ? "Recorded. That address will not be mailed again." : "Recorded.")); if (r) setBounce({ email: "", kind: "HARD", reason: "" }); };

  return (
    <section className="crm-panel" aria-label="Sending">
      <h2>E-mail and messages</h2>
      <p className="crm-muted">Real e-mail goes only to people who agreed to marketing and haven't opted out, and only after you confirm the exact number of recipients. Text and WhatsApp are recorded but not sent until a provider is connected. Social posting is not connected.</p>
      <ul aria-label="Channels">{arr(settings.channels).map((c) => <li key={c.id}>{c.id}: {c.live ? "Live" : "Not live"}. {c.note}</li>)}</ul>

      <form onSubmit={saveSettings} aria-label="Sender details" style={{ display: "grid", gap: 8, maxWidth: 560 }}>
        <label>Postal address shown in every e-mail<input value={address} onChange={(e) => setAddress(e.target.value)} placeholder="Company, street, city" /></label>
        <label>Most messages per day<input type="number" min="1" max="5000" value={cap} onChange={(e) => setCap(e.target.value)} /></label>
        <p className="crm-muted">Sent today: {settings.sentToday || 0}. {settings.tracking ? "Opens and clicks are tracked." : "Open and click tracking is off until the server has a public address."}</p>
        <button className="btn-secondary">Save sender details</button>
      </form>

      <h3>E-mail designer</h3>
      <form onSubmit={saveTpl} aria-label="Template" style={{ display: "grid", gap: 8, maxWidth: 640 }}>
        <input aria-label="Template name" placeholder="Template name" value={tpl.name} onChange={(e) => setTpl({ ...tpl, name: e.target.value })} />
        <input aria-label="Subject" placeholder="Subject (you can use {{firstName}})" value={tpl.subject} onChange={(e) => setTpl({ ...tpl, subject: e.target.value })} />
        <input aria-label="Preview text" placeholder="Preview text (optional)" value={tpl.preheader} onChange={(e) => setTpl({ ...tpl, preheader: e.target.value })} />
        {tpl.blocks.map((b, i) => (
          <fieldset key={i} style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
            <legend>Block {i + 1}</legend>
            <select aria-label={`Block ${i + 1} type`} value={b.type} onChange={(e) => setBlock(i, { type: e.target.value })}>{BLOCKS.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select>
            {(b.type === "HEADING" || b.type === "TEXT") && <textarea aria-label={`Block ${i + 1} text`} value={b.text || ""} onChange={(e) => setBlock(i, { text: e.target.value })} />}
            {b.type === "IMAGE" && <><input aria-label={`Block ${i + 1} image address`} placeholder="https://…" value={b.url || ""} onChange={(e) => setBlock(i, { url: e.target.value })} /><input aria-label={`Block ${i + 1} image description`} placeholder="Describe the image" value={b.alt || ""} onChange={(e) => setBlock(i, { alt: e.target.value })} /></>}
            {b.type === "BUTTON" && <><input aria-label={`Block ${i + 1} button label`} placeholder="Button label" value={b.label || ""} onChange={(e) => setBlock(i, { label: e.target.value })} /><input aria-label={`Block ${i + 1} button link`} placeholder="https://…" value={b.url || ""} onChange={(e) => setBlock(i, { url: e.target.value })} /></>}
            {tpl.blocks.length > 1 && <button type="button" className="btn-secondary" onClick={() => setTpl({ ...tpl, blocks: tpl.blocks.filter((_, n) => n !== i) })}>Remove block {i + 1}</button>}
          </fieldset>
        ))}
        <div style={{ display: "flex", gap: 8 }}>
          <button type="button" className="btn-secondary" disabled={tpl.blocks.length >= 40} onClick={() => setTpl({ ...tpl, blocks: [...tpl.blocks, { type: "TEXT", text: "" }] })}>Add a block</button>
          <button className="btn" disabled={!tpl.name.trim() || !tpl.subject.trim()}>{tpl.id ? "Update template" : "Save template"}</button>
        </div>
      </form>
      {templates.length === 0 ? <p className="crm-muted">No templates yet.</p> : <ul aria-label="Templates">{templates.map((t) => (
        <li key={t.id}><strong>{t.name}</strong> · {t.subject}{" "}
          <button type="button" className="btn-secondary" onClick={() => setTpl({ id: t.id, name: t.name || "", subject: t.subject || "", preheader: t.preheader || "", blocks: arr(t.blocks).length ? t.blocks : [{ type: "TEXT", text: "" }] })}>Edit {t.name}</button>{" "}
          <button type="button" className="btn-secondary" onClick={() => showPreview(t.id)}>Preview {t.name}</button>{" "}
          <button type="button" className="btn-secondary" onClick={() => act(() => emTestSend(t.id), "A test copy was sent to your own address.")}>Send test of {t.name} to me</button>{" "}
          <button type="button" className="btn-secondary" onClick={() => act(() => emDeleteTemplate(t.id), "Template deleted.")}>Delete {t.name}</button></li>))}</ul>}
      {preview && <iframe title="Template preview" sandbox="" srcDoc={preview} style={{ width: "100%", height: 320, border: "1px solid #ddd" }} />}

      <h3>New send</h3>
      <form onSubmit={saveSend} aria-label="New send" style={{ display: "grid", gap: 8, maxWidth: 640 }}>
        <input aria-label="Send name" placeholder="Name this send" value={send.name} onChange={(e) => setSend({ ...send, name: e.target.value })} />
        <select aria-label="Channel" value={send.channel} onChange={(e) => setSend({ ...send, channel: e.target.value })}><option value="EMAIL">E-mail</option><option value="SMS">Text message (recorded only)</option><option value="WHATSAPP">WhatsApp (recorded only)</option></select>
        <select aria-label="Send list" value={send.listId} onChange={(e) => setSend({ ...send, listId: e.target.value })}><option value="">Choose a list…</option>{lists.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select>
        {send.channel === "EMAIL" ? <>
          <select aria-label="Template A" value={send.variantA} onChange={(e) => setSend({ ...send, variantA: e.target.value })}><option value="">Choose a template…</option>{templates.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select>
          <select aria-label="Template B" value={send.variantB} onChange={(e) => setSend({ ...send, variantB: e.target.value })}><option value="">No A/B test</option>{templates.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select>
          {send.variantB && <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
            <label>Test group % <input type="number" min="10" max="50" value={send.testPercent} onChange={(e) => setSend({ ...send, testPercent: e.target.value })} /></label>
            <label>Wait hours <input type="number" min="1" max="72" value={send.waitHours} onChange={(e) => setSend({ ...send, waitHours: e.target.value })} /></label>
            <label>Winner by <select value={send.metric} onChange={(e) => setSend({ ...send, metric: e.target.value })}><option value="OPEN">Opens</option><option value="CLICK">Clicks</option></select></label>
          </div>}
        </> : <textarea aria-label="Message" placeholder="Message text" value={send.body} onChange={(e) => setSend({ ...send, body: e.target.value })} />}
        <button className="btn" disabled={!send.name.trim() || !send.listId}>Save draft</button>
      </form>

      {sends.length === 0 ? <p className="crm-muted">No sends yet.</p> : <ul aria-label="Sends">{sends.map((s) => { const d = obj(detail[s.id]); const a = obj(d.audience); const r = obj(d.results); return (
        <li key={s.id}><strong>{s.name}</strong> · {s.channel} · {String(s.status || "").toLowerCase()} · sent {s.sent || 0}, failed {s.failed || 0}, skipped {s.skipped || 0}{s.winner ? ` · winner ${s.winner}` : ""}{s.pausedReason ? ` · ${s.pausedReason}` : ""}{" "}
          {s.status === "DRAFT" && <button type="button" className="btn-secondary" onClick={() => checkAudience(s.id)}>Count recipients for {s.name}</button>}{" "}
          {s.status === "DRAFT" && <button type="button" className="btn-secondary" onClick={() => act(() => emDeleteSend(s.id), "Draft deleted.")}>Delete {s.name}</button>}
          {["SENDING", "TESTING"].includes(s.status) && <button type="button" className="btn-secondary" onClick={() => act(() => emPause(s.id), "Paused.")}>Pause {s.name}</button>}{" "}
          {s.status === "PAUSED" && <button type="button" className="btn-secondary" onClick={() => act(() => emResume(s.id), "Resumed.")}>Resume {s.name}</button>}{" "}
          {["SENDING", "TESTING", "PAUSED"].includes(s.status) && <button type="button" className="btn-secondary" onClick={() => act(() => emCancel(s.id), "Cancelled.")}>Cancel {s.name}</button>}{" "}
          {s.status !== "DRAFT" && <button type="button" className="btn-secondary" onClick={() => results(s.id)}>Results of {s.name}</button>}
          {a.canMail !== undefined && <div role="group" aria-label={`Confirm ${s.name}`}>
            <p>{a.canMail} people can be mailed; {a.leftOut} are left out (no consent, opted out, suppressed or no address). Limit {a.dailyCap} a day.</p>
            <label>Type {a.canMail} to confirm<input aria-label={`Confirm count for ${s.name}`} value={d.confirm || ""} onChange={(e) => setDetail({ ...detail, [s.id]: { ...d, confirm: e.target.value } })} /></label>{" "}
            <button type="button" className="btn" disabled={Number(d.confirm) !== a.canMail || a.canMail === 0} onClick={() => start(s.id)}>Start sending {s.name}</button></div>}
          {r.note !== undefined && <div aria-label={`Results ${s.name}`}>
            <table><thead><tr><th>Version</th><th>Sent</th><th>Opened</th><th>Clicked</th><th>Bounced</th></tr></thead>
              <tbody>{arr(r.variants).map((v) => <tr key={v.key}><td>{v.key}</td><td>{v.sent}</td><td>{v.opened}</td><td>{v.clicked}</td><td>{v.bounced}</td></tr>)}</tbody></table>
            <p className="crm-muted">{r.note}</p></div>}
        </li>); })}</ul>}

      <h3>Report a bounce</h3>
      <form onSubmit={report} aria-label="Report a bounce" style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
        <input aria-label="Bounced address" placeholder="Address that bounced" value={bounce.email} onChange={(e) => setBounce({ ...bounce, email: e.target.value })} />
        <select aria-label="Bounce kind" value={bounce.kind} onChange={(e) => setBounce({ ...bounce, kind: e.target.value })}><option value="HARD">Permanent</option><option value="SOFT">Temporary</option><option value="COMPLAINT">Complaint</option></select>
        <input aria-label="Bounce reason" placeholder="Reason (optional)" value={bounce.reason} onChange={(e) => setBounce({ ...bounce, reason: e.target.value })} />
        <button className="btn-secondary" disabled={!bounce.email.trim()}>Record bounce</button>
      </form>
      <p className="crm-muted">Delivery-failure notices that reach the support mailbox are recorded automatically. Permanent bounces and complaints stop all future mail to that address; three temporary bounces in 30 days do the same.</p>
    </section>
  );
}
