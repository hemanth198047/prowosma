import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { addTicketComment, emailTicketReply, campaignPerformance, getRecord, publishArticle, setTicketStatus, startRenewal, terminateContract, updateRecord } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { listCanned, renderCanned, mergeTicket, splitTicket, ticketChildren, ticketCsatLink, supportEmailFeedback } from "../../api/crm";
import { money } from "./crmConfig";

function useRecord(kind, id, fallback) {
  const [rec, setRec] = useState(null);
  const [error, setError] = useState("");
  const load = useCallback(() => getRecord(kind, id).then((r) => { setRec(r); setError(""); }).catch((e) => setError(apiErrorMessage(e, fallback))), [kind, id, fallback]);
  useEffect(() => { load(); }, [load]);
  return { rec, setRec, error, load };
}

const Gone = ({ kind, text, error }) => <div className="empty-state" role="alert"><h2>{text}</h2><p>{error}</p><Link to={`/crm/${kind}`}>Back</Link></div>;

const SLA_LABEL = { MET: "Met", ON_TRACK: "On track", AT_RISK: "At risk", BREACHED: "Breached" };

export function TicketRecord() {
  const { id } = useParams();
  const { can } = useOutletContext();
  const { show } = useToast();
  const { rec: t, setRec, error } = useRecord("tickets", id, "Couldn't open this ticket.");
  const [body, setBody] = useState("");
  const [internal, setInternal] = useState(false);
  const [resolving, setResolving] = useState(false);
  const [resolution, setResolution] = useState("");
  const [mailing, setMailing] = useState(false);
  const [mailError, setMailError] = useState("");
  const [canned, setCanned] = useState([]);
  const [children, setChildren] = useState([]);
  const [link, setLink] = useState("");
  const [mergeTo, setMergeTo] = useState("");
  const [splitSubject, setSplitSubject] = useState("");
  useEffect(() => { listCanned().then(setCanned).catch(() => setCanned([])); }, []);
  useEffect(() => { ticketChildren(id).then(setChildren).catch(() => setChildren([])); }, [id, t?.version]);
  if (error) return <Gone kind="tickets" text="Can't open this ticket" error={error} />;
  if (!t) return <p role="status">Loading…</p>;
  const act = async (fn, ok) => { try { setRec(await fn()); show(ok, "success"); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  const canEdit = can("TICKET", "UPDATE") && t.status !== "CLOSED";
  const status = (s, r) => act(() => setTicketStatus(id, s, r), "Updated");
  const mail = async () => {
    setMailing(true); setMailError("");
    try { setRec(await emailTicketReply(id, body.trim())); setBody(""); show("E-mailed and saved on the ticket", "success"); }
    catch (e) { setMailError(`${apiErrorMessage(e, "The e-mail wasn't sent.")} Nothing was saved on the ticket.`); } finally { setMailing(false); }
  };
  return (
    <article className="crm-record" aria-label={t.number}>
      <p><Link to="/crm/tickets">← Tickets</Link></p>
      <h2>{t.number} · {t.subject}</h2>
      <dl className="crm-facts">
        <div><dt>Status</dt><dd>{t.status.replace("_", " ")}</dd></div>
        <div><dt>Priority</dt><dd>{t.priority}</dd></div>
        <div><dt>First response</dt><dd>{SLA_LABEL[t.responseState] || "—"}</dd></div>
        <div><dt>Resolution</dt><dd>{SLA_LABEL[t.resolutionState] || "—"}{t.resolutionDueAt ? ` · due ${new Date(t.resolutionDueAt).toLocaleString()}` : ""}</dd></div>
        <div><dt>Assigned to</dt><dd>{t.ownerEmail || "—"}</dd></div>
      </dl>
      {t.escalationLevel > 0 && <p role="status"><strong>Escalated</strong> (level {t.escalationLevel}) {t.escalatedAt ? `on ${new Date(t.escalatedAt).toLocaleString()}` : ""}</p>}
      {t.parentId && <p>Child of <Link to={`/crm/tickets/${t.parentId}`}>another ticket</Link></p>}
      {children.length > 0 && <p>Child tickets: {children.map((c) => <Link key={c.id} to={`/crm/tickets/${c.id}`} style={{ marginRight: 8 }}>{c.number} ({c.status.replace("_", " ")})</Link>)}</p>}
      {t.csatScore != null && <p>Customer rating: <strong>{t.csatScore}/5</strong>{t.npsScore != null ? ` · would recommend ${t.npsScore}/10` : ""}{t.csatComment ? ` · "${t.csatComment}"` : ""}</p>}
      {t.description && <p>{t.description}</p>}
      {t.resolution && <p><strong>Resolution:</strong> {t.resolution}</p>}
      <div className="crm-actions">
        {canEdit && t.status === "OPEN" && <button type="button" className="btn-secondary" onClick={() => status("IN_PROGRESS")}>Start work</button>}
        {canEdit && ["OPEN", "IN_PROGRESS"].includes(t.status) && <button type="button" className="btn-secondary" onClick={() => status("WAITING_CUSTOMER")}>Waiting on customer</button>}
        {canEdit && t.status === "WAITING_CUSTOMER" && <button type="button" className="btn-secondary" onClick={() => status("IN_PROGRESS")}>Customer replied</button>}
        {canEdit && t.status !== "RESOLVED" && !resolving && <button type="button" className="btn-primary" onClick={() => setResolving(true)}>Resolve</button>}
        {canEdit && t.status === "RESOLVED" && <button type="button" className="btn-secondary" onClick={() => status("CLOSED")}>Close</button>}
        {can("TICKET", "UPDATE") && ["RESOLVED", "CLOSED"].includes(t.status) && <button type="button" className="btn-secondary" onClick={() => status("OPEN")}>Reopen</button>}
      </div>
      {resolving && (
        <span className="crm-lost">
          <input aria-label="How was it resolved?" placeholder="How was it resolved?" value={resolution} onChange={(e) => setResolution(e.target.value)} />
          <button type="button" className="btn-primary" disabled={!resolution.trim()} onClick={() => { status("RESOLVED", resolution.trim()); setResolving(false); }}>Mark resolved</button>
          <button type="button" className="btn-secondary" onClick={() => setResolving(false)}>Cancel</button>
        </span>
      )}
      {canEdit && (
        <details className="crm-panel">
          <summary>More: merge, split, customer feedback</summary>
          <div style={{ display: "grid", gap: 8, marginTop: 8 }}>
            <label>Merge this ticket into (ticket id from its address)<input value={mergeTo} onChange={(e) => setMergeTo(e.target.value.trim())} placeholder="Paste the other ticket's id" /></label>
            <button type="button" className="btn-secondary" disabled={!mergeTo} onClick={async () => { try { await mergeTicket(id, mergeTo); show("Merged. This ticket is now closed and points to the other one.", "success"); window.location.assign(`/crm/tickets/${mergeTo}`); } catch (e) { show(apiErrorMessage(e, "Couldn't merge."), "error"); } }}>Merge</button>
            <label>Open a child ticket<input value={splitSubject} onChange={(e) => setSplitSubject(e.target.value)} placeholder="Subject of the child ticket" /></label>
            <button type="button" className="btn-secondary" disabled={!splitSubject.trim()} onClick={async () => { try { const c = await splitTicket(id, { subject: splitSubject.trim() }); setSplitSubject(""); show(`Opened ${c.number}`, "success"); setChildren(await ticketChildren(id)); } catch (e) { show(apiErrorMessage(e, "Couldn't open the child ticket."), "error"); } }}>Open child ticket</button>
            {["RESOLVED", "CLOSED"].includes(t.status) && t.csatScore == null && (
              <><button type="button" className="btn-secondary" onClick={async () => { try { const r = await ticketCsatLink(id); setLink(`${window.location.origin}${r.path}`); } catch (e) { show(apiErrorMessage(e, "Couldn't make a link."), "error"); } }}>Get a customer feedback link</button>
                <button type="button" className="btn-secondary" onClick={async () => { try { const r = await supportEmailFeedback(id); show(`Feedback link e-mailed to ${r.to}.`, "success"); } catch (e) { show(apiErrorMessage(e, "Couldn't e-mail the link."), "error"); } }}>E-mail the feedback link</button>
                {link && <p>Send this to the customer (it is shown only now, and works for 30 days): <code>{link}</code></p>}</>
            )}
          </div>
        </details>
      )}
      <h3>Conversation</h3>
      <ul className="crm-timeline">
        {t.comments.length === 0 && <li className="crm-muted">No replies yet.</li>}
        {t.comments.map((c) => <li key={c.id}><strong>{c.author}</strong>{c.internal && <span className="crm-muted"> · internal note</span>}<p>{c.body}</p></li>)}
      </ul>
      {canEdit && (
        <form className="crm-activity-form" aria-label="Reply" onSubmit={(e) => { e.preventDefault(); act(() => addTicketComment(id, body, internal), internal ? "Note added" : "Reply added").then(() => setBody("")); }}>
          {canned.length > 0 && <select aria-label="Insert a canned reply" value="" onChange={async (e) => { if (!e.target.value) return; try { const r = await renderCanned(e.target.value, id); setBody((b) => (b ? b + "\n" : "") + r.text); } catch (x) { show(apiErrorMessage(x, "Couldn't insert that reply."), "error"); } }}><option value="">Insert a canned reply…</option>{canned.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select>}
          <textarea aria-label="Reply text" rows={3} value={body} onChange={(e) => setBody(e.target.value)} placeholder="Write a reply or an internal note" />
          <label><input type="checkbox" checked={internal} onChange={(e) => setInternal(e.target.checked)} /> Internal note (not for the customer)</label>
          <button type="submit" className="btn-primary" disabled={!body.trim()}>{internal ? "Add note" : "Send reply"}</button>
          {!internal && <button type="button" className="btn-secondary" disabled={!body.trim() || mailing} onClick={mail}>{mailing ? "Sending…" : "Send as e-mail to the customer"}</button>}
          <p className="crm-muted">"Send reply" saves it on the ticket only. "Send as e-mail" also e-mails the contact, and is saved on the ticket only if the e-mail goes out.</p>
          {mailError && <p role="alert" className="crm-error">{mailError}</p>}
        </form>
      )}
    </article>
  );
}

export function ContractRecord() {
  const { id } = useParams();
  const { can } = useOutletContext();
  const { show } = useToast();
  const navigate = useNavigate();
  const { rec: c, setRec, error } = useRecord("contracts", id, "Couldn't open this contract.");
  const [reason, setReason] = useState("");
  const [ending, setEnding] = useState(false);
  if (error) return <Gone kind="contracts" text="Can't open this contract" error={error} />;
  if (!c) return <p role="status">Loading…</p>;
  const fail = (e) => show(apiErrorMessage(e, "That didn't work."), "error");
  return (
    <article className="crm-record" aria-label={c.number}>
      <p><Link to="/crm/contracts">← Contracts</Link>{c.quoteId && <> · <Link to={`/crm/quotes/${c.quoteId}`}>Quote</Link></>}</p>
      <h2>{c.number} · {c.title}</h2>
      <dl className="crm-facts">
        <div><dt>State</dt><dd>{c.state.replace("_", " ")}</dd></div>
        <div><dt>Value</dt><dd>{money(c.value, c.currency)}</dd></div>
        <div><dt>Starts</dt><dd>{c.startDate}</dd></div>
        <div><dt>Ends</dt><dd>{c.endDate}{c.daysLeft != null && c.state !== "TERMINATED" ? ` (${c.daysLeft >= 0 ? `${c.daysLeft} days left` : `ended ${-c.daysLeft} days ago`})` : ""}</dd></div>
        <div><dt>Renewal notice</dt><dd>{c.noticeDays} days{c.autoRenew ? " · renews automatically" : ""}</dd></div>
      </dl>
      {c.terminationReason && <p>Terminated: {c.terminationReason}</p>}
      <div className="crm-actions">
        {["RENEWAL_DUE", "EXPIRED"].includes(c.state) && !c.renewalDealId && can("CONTRACT", "UPDATE") && (
          <button type="button" className="btn-primary" onClick={() => startRenewal(id).then((d) => { show("Renewal deal opened", "success"); navigate(`/crm/deals/${d.id}`); }).catch(fail)}>Start renewal deal</button>
        )}
        {c.renewalDealId && <Link to={`/crm/deals/${c.renewalDealId}`}>Renewal deal</Link>}
        {c.state !== "TERMINATED" && can("CONTRACT", "UPDATE") && !ending && <button type="button" className="btn-secondary" onClick={() => setEnding(true)}>Terminate</button>}
      </div>
      {ending && (
        <span className="crm-lost">
          <input aria-label="Why is it ending?" placeholder="Why is it ending?" value={reason} onChange={(e) => setReason(e.target.value)} />
          <button type="button" className="btn-primary" disabled={!reason.trim()} onClick={() => terminateContract(id, reason.trim()).then((r) => { setRec(r); setEnding(false); show("Contract terminated", "success"); }).catch(fail)}>Confirm</button>
          <button type="button" className="btn-secondary" onClick={() => setEnding(false)}>Cancel</button>
        </span>
      )}
    </article>
  );
}

export function CampaignRecord() {
  const { id } = useParams();
  const { rec: c, error } = useRecord("campaigns", id, "Couldn't open this campaign.");
  const [perf, setPerf] = useState(null);
  useEffect(() => { campaignPerformance(id).then(setPerf).catch(() => setPerf({ unavailable: true })); }, [id]);
  if (error) return <Gone kind="campaigns" text="Can't open this campaign" error={error} />;
  if (!c) return <p role="status">Loading…</p>;
  const won = Object.entries(perf?.wonValueByCurrency || {});
  return (
    <article className="crm-record" aria-label={c.name}>
      <p><Link to="/crm/campaigns">← Campaigns</Link></p>
      <h2>{c.name}</h2>
      <dl className="crm-facts">
        <div><dt>Type</dt><dd>{c.type}</dd></div><div><dt>Status</dt><dd>{c.status}</dd></div>
        <div><dt>Budget</dt><dd>{money(c.budget, c.currency)}</dd></div><div><dt>Spent</dt><dd>{money(c.actualCost, c.currency)}</dd></div>
        <div><dt>Dates</dt><dd>{c.startDate || "—"} to {c.endDate || "—"}</dd></div>
      </dl>
      {c.goal && <p>Goal: {c.goal}</p>}
      <section className="crm-panel" aria-label="Results">
        <h3>Results</h3>
        {!perf && <p role="status">Loading…</p>}
        {perf?.unavailable && <p className="crm-muted">Results aren't available right now.</p>}
        {perf?.leadsHidden && <p className="crm-muted">Your role can't see leads, so campaign results are hidden.</p>}
        {perf && perf.leads != null && (
          <>
            <p><strong>{perf.leads}</strong> leads · <strong>{perf.hotLeads}</strong> hot · <strong>{perf.converted}</strong> converted · <strong>{perf.dealsWon}</strong> deals won</p>
            {won.map(([cur, v]) => <p key={cur}>Won value: <strong>{money(v, cur)}</strong></p>)}
            {perf.costPerLead != null && <p>Cost per lead: {money(perf.costPerLead, perf.currency)}</p>}
            {perf.leads === 0 && <p className="crm-muted">No leads are linked to this campaign yet. Set the campaign on a lead to attribute it.</p>}
            {perf.isPartial && <p className="crm-muted">Counting the 100 most recent leads.</p>}
          </>
        )}
      </section>
    </article>
  );
}

export function ArticleRecord() {
  const { id } = useParams();
  const { can } = useOutletContext();
  const { show } = useToast();
  const { rec: a, setRec, error } = useRecord("articles", id, "Couldn't open this article.");
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState({ title: "", body: "" });
  if (error) return <Gone kind="articles" text="Can't open this article" error={error} />;
  if (!a) return <p role="status">Loading…</p>;
  const fail = (e) => show(apiErrorMessage(e, "That didn't work."), "error");
  const canEdit = can("KNOWLEDGE", "UPDATE");
  return (
    <article className="crm-record" aria-label={a.title}>
      <p><Link to="/crm/articles">← Knowledge base</Link></p>
      <h2>{a.title} <span className="crm-muted">{a.status}</span></h2>
      {editing ? (
        <form className="crm-activity-form" aria-label="Edit article" onSubmit={(e) => { e.preventDefault(); updateRecord("articles", id, draft).then((r) => { setRec(r); setEditing(false); show("Saved", "success"); }).catch(fail); }}>
          <input aria-label="Title" value={draft.title} onChange={(e) => setDraft({ ...draft, title: e.target.value })} required />
          <textarea aria-label="Article text" rows={10} value={draft.body} onChange={(e) => setDraft({ ...draft, body: e.target.value })} />
          <div className="crm-actions"><button type="submit" className="btn-primary">Save</button><button type="button" className="btn-secondary" onClick={() => setEditing(false)}>Cancel</button></div>
        </form>
      ) : <div className="crm-article-body">{a.body || <span className="crm-muted">No text yet.</span>}</div>}
      <div className="crm-actions">
        {canEdit && !editing && <button type="button" className="btn-secondary" onClick={() => { setDraft({ title: a.title, body: a.body || "" }); setEditing(true); }}>Edit</button>}
        {canEdit && a.status === "DRAFT" && <button type="button" className="btn-primary" onClick={() => publishArticle(id, true).then((r) => { setRec(r); show("Published", "success"); }).catch(fail)}>Publish</button>}
        {canEdit && a.status === "PUBLISHED" && <button type="button" className="btn-secondary" onClick={() => publishArticle(id, false).then((r) => { setRec(r); show("Moved back to draft", "success"); }).catch(fail)}>Unpublish</button>}
      </div>
      <p className="crm-muted">Published articles are visible to everyone with CRM access. There is no customer-facing help centre yet.</p>
    </article>
  );
}
