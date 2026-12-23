import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { archiveRecord, completeActivity, convertLead, createActivity, dealBrief, getAudit, getDealHistory, getRecord, getTimeline, leadEmailDraft, setLeadStatus, updateRecord } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { KINDS, money } from "./crmConfig";
import { DealQuotes } from "./QuoteViews";
import SuccessPlans from "./SuccessPlans";
import { DealMerge, DealPartner, PartnerPerformance } from "./DealTools";
import { CustomFieldInputs, cleanCustom, useCustomFields } from "./CustomFields";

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
  const defs = useCustomFields(cfg?.type);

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

      {rec.mergedInto && <p className="crm-muted">This record was merged into <Link to={`/crm/${kind}/${rec.mergedInto}`}>another one</Link>.</p>}
      {defs.length > 0 && <CustomValues kind={kind} defs={defs} rec={rec} canEdit={canUpdate && !rec.archived} onSaved={() => { show("Saved", "success"); load(); }} />}
      {kind === "companies" && <SuccessPlans company={rec} can={can} />}
      {kind === "deals" && <DealQuotes deal={rec} can={can} />}
      {kind === "deals" && <DealPartner deal={rec} can={can} onChanged={load} />}
      {kind === "deals" && <DealMerge deal={rec} can={can} onMerged={() => { show("Deals merged", "success"); load(); }} />}
      {kind === "partners" && <PartnerPerformance id={id} can={can} />}
      {kind === "deals" && can("DEAL", "READ") && <AiDraft label="Draft a deal brief with AI" run={() => dealBrief(id)} />}
      {kind === "leads" && can("LEAD", "READ") && rec.status !== "CONVERTED" && <AiDraft label="Draft a first email with AI" goal run={(goal) => leadEmailDraft(id, goal)} />}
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

/** Custom field values of a record, with an edit form for people who may update it. */
function CustomValues({ kind, defs, rec, canEdit, onSaved }) {
  const [editing, setEditing] = useState(false);
  const [values, setValues] = useState({});
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const shown = (d) => { const v = rec.customFields?.[d.key]; return v === undefined || v === null || v === "" ? "—" : typeof v === "boolean" ? (v ? "Yes" : "No") : String(v); };
  const save = async (e) => {
    e.preventDefault(); setSaving(true); setError("");
    try { await updateRecord(kind, rec.id, { customFields: cleanCustom(defs, values), version: rec.version }); setEditing(false); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't save the custom fields.")); } finally { setSaving(false); }
  };
  if (editing) return (
    <form onSubmit={save} aria-label="Edit custom fields">
      <CustomFieldInputs defs={defs} values={values} onChange={setValues} />
      {error && <p role="alert" className="crm-error">{error}</p>}
      <button type="submit" className="btn-primary" disabled={saving}>{saving ? "Saving…" : "Save"}</button>{" "}
      <button type="button" className="btn-secondary" onClick={() => setEditing(false)}>Cancel</button>
    </form>
  );
  return (
    <section aria-label="Custom fields">
      <dl className="crm-facts">{defs.map((d) => <div key={d.key}><dt>{d.label}</dt><dd>{shown(d)}</dd></div>)}</dl>
      {canEdit && <button type="button" className="btn-secondary" onClick={() => { setValues({ ...(rec.customFields || {}) }); setEditing(true); }}>Edit custom fields</button>}
    </section>
  );
}

/** A draft from the AI assistant. Always labelled; never applied or sent; says why when AI is unavailable. */
function AiDraft({ label, run, goal }) {
  const [open, setOpen] = useState(false);
  const [text, setText] = useState("");
  const [g, setG] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState(null);
  const [result, setResult] = useState(null);
  const go = async () => {
    setBusy(true); setProblem(null); setResult(null);
    try { setResult(await run(g.trim() || undefined)); }
    catch (e) { const d = e?.response?.data; setProblem({ message: d?.message || "The AI couldn't help with this right now.", hint: d?.hint }); }
    finally { setBusy(false); }
  };
  if (!open) return <p><button type="button" className="btn-secondary" onClick={() => setOpen(true)}>{label}</button></p>;
  return (
    <section className="crm-ai" aria-label={label}>
      {goal && <label className="crm-field"><span>What should the email achieve?</span><input value={g} maxLength={300} placeholder="Introduce us and ask for a short call" onChange={(e) => setG(e.target.value)} /></label>}
      <button type="button" className="btn-primary" disabled={busy} onClick={go}>{busy ? "Writing…" : result ? "Try again" : "Write it"}</button>{" "}
      <button type="button" className="btn-secondary" onClick={() => setOpen(false)}>Close</button>
      <p className="crm-muted">Names, stage and amounts are sent to your workspace's AI provider. Email addresses and phone numbers are not.</p>
      {problem && <p role="alert" className="crm-error">{problem.message} {problem.hint}</p>}
      {result && <><p className="crm-muted" role="note">{result.label}</p><pre className="crm-draft" aria-label="AI draft">{result.text}</pre>
        <button type="button" className="btn-secondary" onClick={() => { navigator.clipboard?.writeText(result.text); setText("Copied"); }}>Copy</button> <span className="crm-muted" role="status">{text}</span></>}
    </section>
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
