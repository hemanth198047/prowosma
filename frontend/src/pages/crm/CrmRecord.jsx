import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { archiveRecord, completeActivity, convertLead, createActivity, getAudit, getDealHistory, getRecord, getTimeline, setLeadStatus } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { KINDS, money } from "./crmConfig";
import { DealQuotes } from "./QuoteViews";

const ACTIVITY_TYPES = ["NOTE", "CALL", "EMAIL", "MEETING", "FOLLOW_UP"];

/** One record with its timeline, history and the actions that make sense for it (convert a lead, close a deal, log a call). */
export default function CrmRecord() {
  const { kind, id } = useParams();
  const cfg = KINDS[kind];
  const { can } = useOutletContext();
  const { show } = useToast();
  const navigate = useNavigate();
  const [rec, setRec] = useState(null);
  const [error, setError] = useState("");
  const [timeline, setTimeline] = useState([]);
  const [history, setHistory] = useState([]);
  const [tab, setTab] = useState("timeline");

  const load = useCallback(async () => {
    try {
      setError("");
      setRec(await getRecord(kind, id));
      if (cfg.noTimeline) return;
      const [t, h] = await Promise.all([
        getTimeline(cfg.type, id, { size: 50 }).catch(() => ({ items: [] })),
        (kind === "deals" ? getDealHistory(id) : getAudit(cfg.type, id)).catch(() => []),
      ]);
      setTimeline(t.items || []); setHistory(h || []);
    } catch (e) { setRec(null); setError(apiErrorMessage(e, "Couldn't open this record.")); }
  }, [kind, id, cfg?.type]);
  useEffect(() => { if (cfg) load(); }, [cfg, load]);

  if (!cfg) return <div className="empty-state"><h2>Not found</h2><Link to="/crm">Back to the CRM</Link></div>;
  if (error) return <div className="empty-state" role="alert"><h2>Can't open this {cfg.singular}</h2><p>{error}</p><Link to={`/crm/${kind}`}>Back to {cfg.title.toLowerCase()}</Link></div>;
  if (!rec) return <p role="status">Loading…</p>;

  const title = rec.displayName || rec.name;
  const canUpdate = can(cfg.type, "UPDATE");

  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };

  return (
    <article className="crm-record" aria-label={title}>
      <p><Link to={`/crm/${kind}`}>← {cfg.title}</Link></p>
      <h2>{title}</h2>
      <dl className="crm-facts">
        {cfg.columns.filter(([k]) => k !== cfg.columns[0][0]).map(([k, label]) => (
          <div key={k}><dt>{label}</dt><dd>{k === "amount" ? money(rec.amount, rec.currency) : Array.isArray(rec[k]) ? rec[k].join(", ") || "—" : rec[k] || "—"}</dd></div>
        ))}
        {kind === "leads" && rec.scoreExplanation?.length > 0 && (
          <div><dt>Why this score</dt><dd>{rec.scoreExplanation.map((h) => `${h.label} (${h.points > 0 ? "+" : ""}${h.points})`).join(", ")}</dd></div>
        )}
      </dl>

      {kind === "deals" && <DealQuotes deal={rec} can={can} />}
      <div className="crm-actions">
        {kind === "leads" && canUpdate && rec.status !== "CONVERTED" && rec.status !== "DISQUALIFIED" && (
          <>
            <LeadConvert lead={rec} onDone={(r) => { show("Lead converted", "success"); navigate(r.deal ? `/crm/deals/${r.deal.id}` : `/crm/contacts/${r.contact.id}`); }} />
            <DisqualifyButton onConfirm={(reason) => act(() => setLeadStatus(id, "DISQUALIFIED", reason), "Lead disqualified")} />
          </>
        )}
        {kind === "leads" && rec.status === "CONVERTED" && <p>Converted{rec.convertedContactId && <> — <Link to={`/crm/contacts/${rec.convertedContactId}`}>contact</Link></>}{rec.convertedDealId && <> · <Link to={`/crm/deals/${rec.convertedDealId}`}>deal</Link></>}</p>}
        {can(cfg.type, "DELETE") && !rec.archived && <button type="button" className="btn-secondary" onClick={() => act(() => archiveRecord(kind, id), "Archived")}>Archive</button>}
        {rec.archived && <span className="crm-muted">Archived</span>}
      </div>

      {cfg.noTimeline ? <GenericFacts rec={rec} cfg={cfg} /> : <>
      <div role="tablist" className="crm-tabs">
        <button role="tab" aria-selected={tab === "timeline"} className={"crm-tab" + (tab === "timeline" ? " active" : "")} onClick={() => setTab("timeline")}>Timeline</button>
        <button role="tab" aria-selected={tab === "history"} className={"crm-tab" + (tab === "history" ? " active" : "")} onClick={() => setTab("history")}>{kind === "deals" ? "Stage history" : "Change history"}</button>
      </div>

      {tab === "timeline" ? (
        <>
          {can("ACTIVITY", "CREATE") && !rec.archived && <ActivityForm links={[`${cfg.type}:${id}`]} onSaved={() => { show("Logged", "success"); load(); }} />}
          {timeline.length === 0 && <p className="crm-muted">Nothing logged yet.</p>}
          <ul className="crm-timeline">
            {timeline.map((a) => (
              <li key={a.id}>
                <strong>{a.type.replace("_", " ")}</strong> {a.subject}
                <span className="crm-muted"> · {a.status}{a.createdBy ? ` · ${a.createdBy}` : ""}</span>
                {a.description && <p>{a.description}</p>}
                {a.status === "PLANNED" && can("ACTIVITY", "UPDATE") && <button type="button" className="btn-secondary" onClick={() => act(() => completeActivity(a.id), "Marked done")}>Mark done</button>}
              </li>
            ))}
          </ul>
        </>
      ) : (
        <ul className="crm-timeline">
          {history.length === 0 && <li className="crm-muted">No history yet.</li>}
          {history.map((h) => kind === "deals"
            ? <li key={h.id}>{h.fromStageName ? `${h.fromStageName} → ` : "Created in "}<strong>{h.toStageName}</strong> <span className="crm-muted">· {h.changedBy}</span></li>
            : <li key={h.id}><strong>{h.action}</strong> <span className="crm-muted">· {h.actor}</span> {Object.keys(h.changes || {}).join(", ")}</li>)}
        </ul>
      )}
      </>}
    </article>
  );
}

function GenericFacts({ rec, cfg }) {
  const keys = Object.keys(rec).filter((k) => !["id", "organizationId", "version", "customFields", "tags", "archived", "createdBy", "updatedBy", "updatedAt"].includes(k) && rec[k] != null && rec[k] !== "" && typeof rec[k] !== "object");
  return <dl className="crm-facts" aria-label={`${cfg.singular} details`}>{keys.map((k) => <div key={k}><dt>{k}</dt><dd>{String(rec[k])}</dd></div>)}</dl>;
}

function ActivityForm({ links, onSaved }) {
  const [type, setType] = useState("NOTE");
  const [subject, setSubject] = useState("");
  const [description, setDescription] = useState("");
  const [due, setDue] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const followUp = type === "FOLLOW_UP";
  const submit = async (e) => {
    e.preventDefault(); setSaving(true); setError("");
    try {
      await createActivity({ type, subject: subject.trim(), description: description.trim() || undefined, links,
        ...(followUp ? { status: "PLANNED", dueAt: new Date(due).toISOString() } : {}) });
      setSubject(""); setDescription(""); setDue(""); onSaved();
    } catch (err) { setError(apiErrorMessage(err, "Couldn't log that.")); } finally { setSaving(false); }
  };
  return (
    <form className="crm-activity-form" onSubmit={submit} aria-label="Log an activity">
      <select aria-label="Activity type" value={type} onChange={(e) => setType(e.target.value)}>{ACTIVITY_TYPES.map((t) => <option key={t} value={t}>{t.replace("_", " ")}</option>)}</select>
      <input aria-label="Subject" placeholder="What happened?" value={subject} onChange={(e) => setSubject(e.target.value)} required />
      {followUp && <input aria-label="Due" type="datetime-local" value={due} onChange={(e) => setDue(e.target.value)} required />}
      <textarea aria-label="Details" placeholder="Details (optional)" value={description} onChange={(e) => setDescription(e.target.value)} rows={2} />
      <button type="submit" className="btn-primary" disabled={saving || !subject.trim() || (followUp && !due)}>{saving ? "Saving…" : "Log"}</button>
      {error && <p role="alert" className="crm-error">{error}</p>}
    </form>
  );
}

function DisqualifyButton({ onConfirm }) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState("");
  if (!open) return <button type="button" className="btn-secondary" onClick={() => setOpen(true)}>Disqualify</button>;
  return (
    <span className="crm-lost">
      <input aria-label="Why is this lead disqualified?" placeholder="Why?" value={reason} onChange={(e) => setReason(e.target.value)} />
      <button type="button" className="btn-primary" disabled={!reason.trim()} onClick={() => onConfirm(reason.trim())}>Confirm</button>
      <button type="button" className="btn-secondary" onClick={() => setOpen(false)}>Cancel</button>
    </span>
  );
}

function LeadConvert({ lead, onDone }) {
  const [open, setOpen] = useState(false);
  const [dealName, setDealName] = useState(`${lead.companyName || lead.displayName} — new deal`);
  const [amount, setAmount] = useState("");
  const [makeDeal, setMakeDeal] = useState(true);
  const [dups, setDups] = useState(null);
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);

  const submit = async (extra = {}) => {
    setSaving(true); setError("");
    try {
      const deal = makeDeal ? { name: dealName.trim(), ...(amount ? { amount: Number(amount) } : {}) } : undefined;
      onDone(await convertLead(lead.id, { deal, ...extra }));
    } catch (e) {
      const d = e?.response?.data;
      if (d?.code === "POSSIBLE_DUPLICATE") setDups(d.matches || []);
      setError(apiErrorMessage(e, "Couldn't convert this lead."));
    } finally { setSaving(false); }
  };

  if (!open) return <button type="button" className="btn-primary" onClick={() => setOpen(true)}>Convert</button>;
  return (
    <form className="crm-convert" aria-label="Convert lead" onSubmit={(e) => { e.preventDefault(); submit(); }}>
      <label><input type="checkbox" checked={makeDeal} onChange={(e) => setMakeDeal(e.target.checked)} /> Also create a deal</label>
      {makeDeal && (<>
        <input aria-label="Deal name" value={dealName} onChange={(e) => setDealName(e.target.value)} required />
        <input aria-label="Deal amount" type="number" min="0" placeholder="Amount" value={amount} onChange={(e) => setAmount(e.target.value)} />
      </>)}
      {error && <p role="alert" className="crm-error">{error}</p>}
      {dups?.length > 0 && (
        <ul aria-label="Existing companies">{dups.map((d) => <li key={d.id}>{d.name} <button type="button" className="btn-secondary" onClick={() => submit({ companyId: d.id })}>Use this company</button></li>)}
          <li><button type="button" className="btn-secondary" onClick={() => submit({ createNewCompany: true })}>Create a new company</button></li></ul>
      )}
      <button type="submit" className="btn-primary" disabled={saving}>{saving ? "Converting…" : "Convert lead"}</button>
      <button type="button" className="btn-secondary" onClick={() => setOpen(false)}>Cancel</button>
    </form>
  );
}
