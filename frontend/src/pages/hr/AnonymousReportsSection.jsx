import { useCallback, useEffect, useState } from "react";
import { fileAnonymousReport, getAnonymousReports, hrReplyAnonymousReport, lookupAnonymousReport, replyAnonymousReport, setAnonymousReportStatus } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const blank = { category: "", subject: "", description: "" };

/** Anonymous reports. Filing stores nothing that says who you are; you follow up with a one-time code. HR sees every report and can answer through the code. */
export default function AnonymousReportsSection({ admin }) {
  const { show } = useToast();
  const [f, setF] = useState(blank);
  const [code, setCode] = useState(null);
  const [look, setLook] = useState({ code: "", report: null, text: "" });
  const [reports, setReports] = useState(null);
  const load = useCallback(() => { if (admin) getAnonymousReports().then(setReports).catch(() => setReports(false)); }, [admin]);
  useEffect(() => { load(); }, [load]);

  async function file(e) {
    e.preventDefault();
    try { const r = await fileAnonymousReport(f); setCode(r); setF(blank); load(); } catch (x) { show(errText(x, "Couldn't send the report."), "error"); }
  }
  async function find(e) {
    e.preventDefault();
    try { setLook({ ...look, report: await lookupAnonymousReport(look.code) }); } catch (x) { setLook({ ...look, report: null }); show(errText(x, "No report matches that code."), "error"); }
  }
  async function answer() {
    try { setLook({ ...look, report: await replyAnonymousReport(look.code, look.text), text: "" }); show("Sent.", "success"); } catch (x) { show(errText(x, "Couldn't send."), "error"); }
  }
  async function hrAct(fn, ok) { try { await fn(); show(ok, "success"); load(); } catch (x) { show(errText(x, "That didn't work."), "error"); } }

  return (
    <section aria-label="Anonymous reports">
      <h3>Report something anonymously</h3>
      <p className="muted">Nothing saved with the report says who sent it: not your account, your employee record or the time of day. You get a code to follow up. Server, proxy and access logs may still show that your account used this page, and when, so don't rely on this to hide that you reported. HR is not emailed when a report arrives, and files can't be attached.</p>
      <form className="crm-panel acc-form-grid" aria-label="Anonymous report" onSubmit={file}>
        <label>Category<input required maxLength={60} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
        <label>Subject<input required maxLength={120} value={f.subject} onChange={(e) => setF({ ...f, subject: e.target.value })} /></label>
        <label>What happened<textarea required rows={4} maxLength={5000} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></label>
        <button className="btn" type="submit">Send anonymously</button>
      </form>
      {code && <div role="status" className="crm-panel"><p>Your code: <strong>{code.code}</strong></p><p className="muted">{code.notice}</p><button className="btn" type="button" onClick={() => setCode(null)}>I have saved it</button></div>}
      <h4>Follow up on a report</h4>
      <form className="crm-panel acc-form-grid" aria-label="Find a report" onSubmit={find}>
        <label>Your code<input required value={look.code} onChange={(e) => setLook({ ...look, code: e.target.value })} /></label>
        <button className="btn" type="submit">Look up</button>
      </form>
      {look.report && <article className="crm-panel" aria-label="Your report">
        <h4>{look.report.subject} ({look.report.status})</h4>
        {look.report.resolution && <p><strong>Resolution:</strong> {look.report.resolution}</p>}
        {look.report.thread.map((m, i) => <p key={i} className="muted">{m.from === "HR" ? "HR" : "You"} on {m.on}: {m.text}</p>)}
        {look.report.status !== "CLOSED" && <><label>Your message<textarea rows={2} maxLength={2000} value={look.text} onChange={(e) => setLook({ ...look, text: e.target.value })} /></label><button className="btn" type="button" disabled={!look.text.trim()} onClick={answer}>Send message</button></>}
      </article>}
      {admin && <>
        <h4>Anonymous reports received{Array.isArray(reports) ? ` (${reports.filter((r) => r.status !== "CLOSED").length} open)` : ""}</h4>
        {reports === false ? <p role="alert">Couldn't load them.</p> : !reports ? <p role="status">Loading…</p> : reports.length === 0 ? <p className="muted">None.</p> : reports.map((r) => (
          <article key={r.id} className="crm-panel">
            <h4>{r.subject} ({r.status})</h4>
            <p className="muted">{r.category}, filed on {r.filedOn}</p>
            <p style={{ whiteSpace: "pre-wrap" }}>{r.description}</p>
            {r.resolution && <p><strong>Resolution:</strong> {r.resolution}</p>}
            {r.thread.map((m, i) => <p key={i} className="muted">{m.from === "HR" ? "HR" : "Reporter"} on {m.on}: {m.text}</p>)}
            {r.actions?.length > 0 && <p className="muted">Handled by: {r.actions.map((a) => `${a.by} (${a.what.toLowerCase()})`).join(", ")}</p>}
            {r.status !== "CLOSED" && <>
              <button className="btn" type="button" onClick={() => { const t = window.prompt("Message to the reporter"); if (t) hrAct(() => hrReplyAnonymousReport(r.id, t), "Sent."); }}>Reply to reporter</button>
              {["INVESTIGATING", "RESOLVED", "CLOSED"].filter((s) => s !== r.status).map((s) => <button key={s} className="btn" type="button" onClick={() => { const res = s === "INVESTIGATING" ? null : window.prompt("How was it resolved?"); if (s !== "INVESTIGATING" && !res) return; hrAct(() => setAnonymousReportStatus(r.id, res ? { status: s, resolution: res } : { status: s }), "Updated."); }}>{s === "INVESTIGATING" ? "Start investigating" : s === "RESOLVED" ? "Mark resolved" : "Close"}</button>)}
            </>}
          </article>))}
      </>}
    </section>
  );
}
