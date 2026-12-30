import { useCallback, useEffect, useState } from "react";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import { getApprovalInbox, getApprovalsRequested, getApprovalsDecided, decideApproval, respondToApproval, cancelApproval, getDelegation, saveDelegation, clearDelegation, saveAlternate } from "../api/approvals";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const when = (v) => (v ? new Date(v).toLocaleString() : "");
const list = (v) => (Array.isArray(v) ? v : []);

function Summary({ rows }) {
  const r = list(rows);
  if (r.length === 0) return null;
  return <dl style={{ margin: "6px 0", display: "grid", gridTemplateColumns: "max-content 1fr", gap: "2px 12px" }}>{r.map((x, i) => <div key={i} style={{ display: "contents" }}><dt style={{ fontWeight: 600 }}>{x.label}</dt><dd style={{ margin: 0 }}>{x.value}</dd></div>)}</dl>;
}

/** One inbox for every decision waiting for me, from any module. I see only what is needed to decide, not the record behind it. */
export default function MyApprovalsPage() {
  const { show } = useToast();
  const [tab, setTab] = useState("inbox");
  const [rows, setRows] = useState({ inbox: [], requested: [], decided: [] });
  const [error, setError] = useState("");
  const [comments, setComments] = useState({});
  const [busy, setBusy] = useState("");
  const [deleg, setDeleg] = useState({ delegateEmail: "", from: "", to: "", alternateEmail: "" });

  const load = useCallback(async () => {
    try {
      const [a, b, c, d] = await Promise.all([getApprovalInbox(), getApprovalsRequested(), getApprovalsDecided(), getDelegation()]);
      setRows({ inbox: list(a), requested: list(b), decided: list(c) });
      setDeleg({ delegateEmail: d?.delegateEmail || "", from: d?.from || "", to: d?.to || "", alternateEmail: d?.alternateEmail || "" });
      setError("");
    } catch (e) { setError(apiErrorMessage(e, "Could not load your approvals.")); }
  }, []);
  useEffect(() => { load(); }, [load]);

  const act = async (key, fn, ok) => {
    setBusy(key);
    try { await fn(); show(ok, "success"); await load(); } catch (e) { show(apiErrorMessage(e, "That didn't go through."), "error"); await load(); } finally { setBusy(""); }
  };
  const decide = (item, decision) => {
    const comment = (comments[item.id] || "").trim();
    if (decision !== "APPROVE" && comment.length < 3) { show("Say why in the comment box first.", "error"); return; }
    return act(item.id + decision, () => decideApproval(item, decision, comment, item.version), decision === "APPROVE" ? "Approved." : decision === "REJECT" ? "Rejected." : "Question sent.");
  };

  const tabs = [["inbox", `Waiting for me (${rows.inbox.length})`], ["requested", "I asked for"], ["decided", "I decided"], ["away", "While I'm away"]];
  return (
    <div className="page-container">
      <PageHeader title="My approvals" subtitle="Everything waiting for your decision, from every module, in one place." />
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div role="tablist" style={{ display: "flex", gap: 8, margin: "12px 0" }}>
        {tabs.map(([k, label]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn-primary" : "btn-secondary"} onClick={() => setTab(k)}>{label}</button>)}
      </div>

      {tab === "inbox" && (rows.inbox.length === 0 ? <p>Nothing is waiting for you.</p> : rows.inbox.map((it) => (
        <section key={`${it.source}-${it.id}`} aria-label={it.title} style={{ border: "1px solid var(--border, #ddd)", borderRadius: 8, padding: 12, margin: "10px 0" }}>
          <h3 style={{ margin: 0 }}>{it.title} {it.proposedByAi && <span title="Proposed by AI">· AI proposal</span>}</h3>
          <p style={{ margin: "4px 0" }}>{it.module}{it.requestedBy ? ` · asked by ${it.requestedBy}` : ""}{it.onBehalfOf ? ` · covering for ${it.onBehalfOf}` : ""}{it.stages > 1 ? ` · step ${it.stage} of ${it.stages}` : ""}{it.expiresAt ? ` · expires ${when(it.expiresAt)}` : ""}</p>
          <Summary rows={it.summary} />
          {it.canDecide === false ? <p role="note">You asked for this yourself, so someone else has to decide it.</p> : (
            <>
              <label>Comment (needed to reject or ask a question)<textarea rows={2} maxLength={500} value={comments[it.id] || ""} onChange={(e) => setComments({ ...comments, [it.id]: e.target.value })} /></label>
              <div style={{ display: "flex", gap: 8, marginTop: 6 }}>
                <button className="btn-primary" disabled={!!busy} onClick={() => decide(it, "APPROVE")}>Approve</button>
                <button className="btn-secondary" disabled={!!busy} onClick={() => decide(it, "REJECT")}>Reject</button>
                {it.source !== "CRM" && <button className="btn-secondary" disabled={!!busy} onClick={() => decide(it, "CLARIFY")}>Ask a question</button>}
              </div>
            </>
          )}
        </section>
      )))}

      {tab === "requested" && (rows.requested.length === 0 ? <p>You haven't asked for anything.</p> : rows.requested.map((it) => (
        <section key={it.id} aria-label={it.title} style={{ borderBottom: "1px solid var(--border, #ddd)", padding: "8px 0" }}>
          <strong>{it.title}</strong> · {String(it.status || "").toLowerCase().replace(/_/g, " ")} · {when(it.createdAt)}
          <Summary rows={it.summary} />
          {it.status === "NEEDS_CLARIFICATION" && (
            <div><label>Your answer<textarea rows={2} maxLength={500} value={comments[it.id] || ""} onChange={(e) => setComments({ ...comments, [it.id]: e.target.value })} /></label>
              <button className="btn-primary" disabled={!!busy} onClick={() => act(it.id, () => respondToApproval(it.id, comments[it.id] || ""), "Answer sent.")}>Send answer</button></div>
          )}
          {["PENDING", "NEEDS_CLARIFICATION"].includes(it.status) && <button className="btn-secondary" disabled={!!busy} onClick={() => act(it.id + "x", () => cancelApproval(it.id, ""), "Cancelled.")}>Cancel request</button>}
        </section>
      )))}

      {tab === "decided" && (rows.decided.length === 0 ? <p>You haven't decided anything yet.</p> : <ul>{rows.decided.map((it) => <li key={it.id}>{it.title} · {String(it.status || "").toLowerCase().replace(/_/g, " ")} · {when(it.createdAt)}</li>)}</ul>)}

      {tab === "away" && (
        <section aria-label="Delegation" style={{ display: "grid", gap: 10, maxWidth: 520 }}>
          <p>Hand your approvals to a colleague for up to 90 days. They decide as themselves and the record shows they covered for you.</p>
          <label>Colleague's e-mail<input value={deleg.delegateEmail} onChange={(e) => setDeleg({ ...deleg, delegateEmail: e.target.value })} /></label>
          <label>From<input type="date" value={deleg.from} onChange={(e) => setDeleg({ ...deleg, from: e.target.value })} /></label>
          <label>To<input type="date" value={deleg.to} onChange={(e) => setDeleg({ ...deleg, to: e.target.value })} /></label>
          <div style={{ display: "flex", gap: 8 }}>
            <button className="btn-primary" disabled={!!busy} onClick={() => act("deleg", () => saveDelegation({ delegateEmail: deleg.delegateEmail, from: deleg.from, to: deleg.to }), "Saved.")}>Save</button>
            <button className="btn-secondary" disabled={!!busy} onClick={() => act("delegx", () => clearDelegation(), "Cleared.")}>Clear</button>
          </div>
          <hr />
          <p>Your standing alternate takes over when you can't approve (you leave, change role, or don't answer in time).</p>
          <label>Alternate's e-mail<input value={deleg.alternateEmail} onChange={(e) => setDeleg({ ...deleg, alternateEmail: e.target.value })} /></label>
          <div><button className="btn-primary" disabled={!!busy} onClick={() => act("alt", () => saveAlternate(deleg.alternateEmail), "Saved.")}>Save alternate</button></div>
        </section>
      )}
    </div>
  );
}
