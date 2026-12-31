import { useCallback, useEffect, useState } from "react";
import { useToast } from "../../components/ToastContext";
import { addCheckProvider, approveCheckProvider, deactivateCheckProvider, getAcknowledgements, getCheckProviders, getChecks, getResumes, openResume, recordCheckConsent, recordCheckResult, requestCheck, reviewCheck, uploadResume, verifyResume, withdrawCheckConsent } from "../../api/recruiting";

const errText = (e, d) => e?.response?.data?.message || d;
const SCOPES = [["IDENTITY", "Identity"], ["CRIMINAL", "Criminal record"], ["EMPLOYMENT", "Employment history"], ["EDUCATION", "Education"], ["REFERENCES", "References"]];
const FIELDS = [["firstName", "First name"], ["lastName", "Last name"], ["email", "E-mail"], ["phone", "Phone"]];

/** Resumes (read for suggestions HR must check) and the background-check record. HR administrators only. */
export default function HiringRecords({ candidates, applications }) {
  const { show } = useToast();
  const run = async (fn, ok, after) => { try { const r = await fn(); if (ok) show(ok, "success"); if (after) await after(r); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); } };
  return (
    <>
      <Resumes candidates={Array.isArray(candidates) ? candidates : []} run={run} />
      <Checks applications={Array.isArray(applications) ? applications : []} run={run} />
      <Acks />
    </>
  );
}

function Resumes({ candidates, run }) {
  const [cid, setCid] = useState(""), [list, setList] = useState([]), [pick, setPick] = useState({}), [vals, setVals] = useState({});
  const load = useCallback(() => (cid ? getResumes(cid).then(setList).catch(() => setList([])) : setList([])), [cid]);
  useEffect(() => { load(); }, [load]);
  const sug = (r) => r.parse?.state === "SUGGESTED" ? r.parse.suggestions || {} : null;
  return (
    <section aria-label="Resumes">
      <h3>Resumes</h3>
      <p className="muted">A resume is virus-scanned, then read on this server for contact details only. Nothing is scored or ranked, and nothing changes on the candidate until you check the details and apply them. Files that haven't been scanned stay locked.</p>
      <label>Candidate<select value={cid} onChange={(e) => { setCid(e.target.value); setPick({}); }}><option value="">Choose…</option>{candidates.map((k) => <option key={k.id} value={k.id}>{k.firstName} {k.lastName}</option>)}</select></label>
      {cid && <label>Add a resume<input type="file" accept=".pdf,.docx,.txt" onChange={(e) => { const f = e.target.files?.[0]; if (f) run(() => uploadResume(cid, f), "Uploaded.", load); e.target.value = ""; }} /></label>}
      {cid && list.length === 0 && <p>No resumes yet.</p>}
      {list.map((r) => { const s = sug(r); return (
        <article key={r.id} className="crm-panel">
          <p><strong>{r.name}</strong> · {r.status === "CLEAN" ? "Scanned clean" : r.status === "QUARANTINED" ? "Not scanned: locked" : "Scan failed: locked"} · {r.parse?.state === "VERIFIED" ? "details checked" : r.parse?.state === "SUGGESTED" ? "details suggested" : r.parse?.state === "UNREADABLE" ? "couldn't be read" : "not read"}{" "}
            {r.status === "CLEAN" && <button className="btn" type="button" onClick={() => run(() => openResume(r.id, r.name))}>Open {r.name}</button>}</p>
          {s && <form aria-label={`Check details from ${r.name}`} onSubmit={(e) => { e.preventDefault(); const body = {}; FIELDS.forEach(([k]) => { if (pick[`${r.id}:${k}`]) body[k] = vals[`${r.id}:${k}`] ?? s[k] ?? ""; }); run(() => verifyResume(r.id, body), "Applied.", load); }}>
            <p>Suggested from the file. Tick what is right, fix it if needed, then apply.</p>
            {FIELDS.filter(([k]) => s[k] != null).map(([k, l]) => <p key={k}><label><input type="checkbox" checked={!!pick[`${r.id}:${k}`]} onChange={(e) => setPick({ ...pick, [`${r.id}:${k}`]: e.target.checked })} /> Use {l}</label>{" "}<input aria-label={`${l} from ${r.name}`} value={vals[`${r.id}:${k}`] ?? s[k]} onChange={(e) => setVals({ ...vals, [`${r.id}:${k}`]: e.target.value })} /></p>)}
            {Array.isArray(s.links) && s.links.length > 0 && <p className="muted">Links found: {s.links.join(", ")}</p>}
            <button className="btn" type="submit" disabled={!Object.keys(pick).some((k) => k.startsWith(r.id) && pick[k])}>Apply ticked details</button>
          </form>}
        </article>); })}
    </section>
  );
}

function Checks({ applications, run }) {
  const [providers, setProviders] = useState([]), [pf, setPf] = useState({ name: "", vettingNote: "" }), [aid, setAid] = useState(""), [data, setData] = useState(null);
  const [cf, setCf] = useState({ scopes: [], method: "SIGNED_FORM", evidenceRef: "" }), [rq, setRq] = useState({ providerId: "", consentId: "", scopes: [] }), [res, setRes] = useState({}), [rev, setRev] = useState({});
  const loadP = useCallback(() => getCheckProviders().then(setProviders).catch(() => setProviders([])), []);
  const loadA = useCallback(() => (aid ? getChecks(aid).then(setData).catch(() => setData(null)) : setData(null)), [aid]);
  useEffect(() => { loadP(); }, [loadP]); useEffect(() => { loadA(); }, [loadA]);
  const tog = (arr, v) => (arr.includes(v) ? arr.filter((x) => x !== v) : [...arr, v]);
  return (
    <section aria-label="Background checks">
      <h3>Background checks</h3>
      <p className="muted">This keeps the record only. It does not contact a provider or spend money: you place the order with the provider yourself and type the outcome in. A check needs the candidate's written consent, an approved provider, and a second administrator to review the result.</p>
      <h4>Providers</h4>
      {providers.length === 0 ? <p>No providers listed.</p> : <table className="crm-table"><thead><tr><th>Provider</th><th>Spending</th><th>Status</th><th /></tr></thead><tbody>{providers.map((p) => <tr key={p.id}><td>{p.name}</td><td>{p.commitmentApproved ? `Approved (${p.approvalReference})` : "Not approved"}</td><td>{p.active ? "Active" : "Off"}</td>
        <td>{!p.commitmentApproved && <button className="btn" type="button" onClick={() => { const ref = window.prompt("Reference of the approval for spending on this provider (for example a purchase order)"); if (ref) run(() => approveCheckProvider(p.id, { approvalReference: ref }), "Spending approved.", loadP); }}>Approve spending on {p.name}</button>}{" "}{p.active && <button className="btn" type="button" onClick={() => run(() => deactivateCheckProvider(p.id), "Provider turned off.", loadP)}>Turn off {p.name}</button>}</td></tr>)}</tbody></table>}
      <form className="crm-panel acc-form-grid" aria-label="Add provider" onSubmit={(e) => { e.preventDefault(); run(() => addCheckProvider(pf), "Provider added.", () => { setPf({ name: "", vettingNote: "" }); loadP(); }); }}>
        <label>Provider name<input required minLength={2} maxLength={120} value={pf.name} onChange={(e) => setPf({ ...pf, name: e.target.value })} /></label>
        <label>How it was vetted<input required minLength={10} maxLength={500} value={pf.vettingNote} onChange={(e) => setPf({ ...pf, vettingNote: e.target.value })} /></label>
        <button className="btn" type="submit">Add provider</button>
      </form>
      <h4>Checks for an application</h4>
      <label>Application<select value={aid} onChange={(e) => setAid(e.target.value)}><option value="">Choose…</option>{applications.map((a) => <option key={a.id} value={a.id}>{a.candidate} · {a.job} · {a.stage}</option>)}</select></label>
      {data && <>
        <form className="crm-panel acc-form-grid" aria-label="Record consent" onSubmit={(e) => { e.preventDefault(); run(() => recordCheckConsent(aid, cf), "Consent recorded.", loadA); }}>
          <fieldset><legend>What the candidate agreed to</legend>{SCOPES.map(([k, l]) => <label key={k}><input type="checkbox" checked={cf.scopes.includes(k)} onChange={() => setCf({ ...cf, scopes: tog(cf.scopes, k) })} /> {l}</label>)}</fieldset>
          <label>How consent was given<select value={cf.method} onChange={(e) => setCf({ ...cf, method: e.target.value })}><option value="SIGNED_FORM">Signed form</option><option value="E_SIGNATURE">E-signature</option><option value="E_MAIL_REPLY">E-mail reply</option></select></label>
          <label>Where the consent is kept<input required minLength={3} maxLength={200} value={cf.evidenceRef} onChange={(e) => setCf({ ...cf, evidenceRef: e.target.value })} /></label>
          <button className="btn" type="submit" disabled={!cf.scopes.length}>Record consent</button>
        </form>
        {data.consents.map((c) => <p key={c.id}>Consent {c.withdrawn ? "(withdrawn)" : `until ${String(c.validUntil).slice(0, 10)}`}: {c.scopes.join(", ")} via {c.method.toLowerCase().replace("_", " ")} ({c.evidenceRef}){" "}{!c.withdrawn && <button className="btn" type="button" onClick={() => { const reason = window.prompt("Why is consent withdrawn?"); if (reason) run(() => withdrawCheckConsent(c.id, { reason }), "Consent withdrawn.", loadA); }}>Withdraw consent</button>}</p>)}
        <form className="crm-panel acc-form-grid" aria-label="Request a check" onSubmit={(e) => { e.preventDefault(); run(() => requestCheck(aid, rq), "Recorded. Now place the order with the provider.", loadA); }}>
          <label>Provider<select required value={rq.providerId} onChange={(e) => setRq({ ...rq, providerId: e.target.value })}><option value="">Choose…</option>{providers.filter((p) => p.active && p.commitmentApproved).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</select></label>
          <label>Consent<select required value={rq.consentId} onChange={(e) => setRq({ ...rq, consentId: e.target.value })}><option value="">Choose…</option>{data.consents.filter((c) => !c.withdrawn).map((c) => <option key={c.id} value={c.id}>{c.scopes.join(", ")}</option>)}</select></label>
          <fieldset><legend>Checks to run</legend>{SCOPES.map(([k, l]) => <label key={k}><input type="checkbox" checked={rq.scopes.includes(k)} onChange={() => setRq({ ...rq, scopes: tog(rq.scopes, k) })} /> {l}</label>)}</fieldset>
          <button className="btn" type="submit" disabled={!rq.scopes.length}>Record the request</button>
        </form>
        {data.checks.map((k) => <article key={k.id} className="crm-panel"><p><strong>{k.providerName}</strong>: {k.scopes.join(", ")} · {k.status.toLowerCase().replace("_", " ")}{k.outcome ? ` · result ${k.outcome.toLowerCase()} (${k.providerReference})` : ""}{k.decision ? ` · ${k.decision.toLowerCase().replace("_", " ")}` : ""}</p>
          {k.summary && <p className="muted">{k.summary}</p>}
          {k.status === "REQUESTED" && <form aria-label="Record result" onSubmit={(e) => { e.preventDefault(); run(() => recordCheckResult(k.id, res[k.id] || {}), "Result recorded.", loadA); }}>
            <label>Outcome<select required value={res[k.id]?.outcome || ""} onChange={(e) => setRes({ ...res, [k.id]: { ...res[k.id], outcome: e.target.value } })}><option value="">Choose…</option><option value="CLEAR">Clear</option><option value="DISCREPANCY">Discrepancy</option><option value="INCONCLUSIVE">Inconclusive</option></select></label>{" "}
            <label>Provider's reference<input required value={res[k.id]?.providerReference || ""} onChange={(e) => setRes({ ...res, [k.id]: { ...res[k.id], providerReference: e.target.value } })} /></label>{" "}
            <label>Short summary<input required value={res[k.id]?.summary || ""} onChange={(e) => setRes({ ...res, [k.id]: { ...res[k.id], summary: e.target.value } })} /></label>{" "}
            <button className="btn" type="submit">Record result</button></form>}
          {k.status === "RESULT_RECORDED" && <form aria-label="Review result" onSubmit={(e) => { e.preventDefault(); run(() => reviewCheck(k.id, rev[k.id] || {}), "Review recorded.", loadA); }}>
            <p className="muted">A different administrator from the one who recorded the result must review it.</p>
            <label>Decision<select required value={rev[k.id]?.decision || ""} onChange={(e) => setRev({ ...rev, [k.id]: { ...rev[k.id], decision: e.target.value } })}><option value="">Choose…</option><option value="CLEARED">Cleared</option><option value="NEEDS_FOLLOW_UP">Needs follow-up</option><option value="NOT_CLEARED">Not cleared</option></select></label>{" "}
            <label>Note<input value={rev[k.id]?.note || ""} onChange={(e) => setRev({ ...rev, [k.id]: { ...rev[k.id], note: e.target.value } })} /></label>{" "}
            {rev[k.id]?.decision === "NOT_CLEARED" && <label><input type="checkbox" checked={!!rev[k.id]?.candidateGivenChanceToRespond} onChange={(e) => setRev({ ...rev, [k.id]: { ...rev[k.id], candidateGivenChanceToRespond: e.target.checked } })} /> The candidate was told what was found and given a chance to respond</label>}{" "}
            <button className="btn" type="submit">Record review</button></form>}
        </article>)}
      </>}
    </section>
  );
}

function Acks() {
  const [rows, setRows] = useState(null);
  useEffect(() => { getAcknowledgements().then(setRows).catch(() => setRows([])); }, []);
  if (!rows) return null;
  return (
    <section aria-label="Confirmation e-mails">
      <h3>Confirmation e-mails</h3>
      {rows.length === 0 ? <p>None sent yet.</p> : <table className="crm-table"><thead><tr><th>When</th><th>To</th><th>Result</th></tr></thead><tbody>{rows.slice(0, 50).map((r) => <tr key={r.applicationId}><td>{String(r.at).slice(0, 16)}</td><td>{r.to}</td><td>{r.status.toLowerCase()}{r.note ? `: ${r.note}` : ""}</td></tr>)}</tbody></table>}
    </section>
  );
}
