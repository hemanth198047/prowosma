import { useCallback, useEffect, useState } from "react";
import { acknowledgeDisciplinary, appealDisciplinary, createDisciplinary, decideDisciplinary, discardDisciplinary, getDisciplinary, getDisciplinarySettings, saveDisciplinarySettings, getMyDisciplinary, issueDisciplinary, listEmployees } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const TYPES = [["VERBAL_WARNING", "Verbal warning"], ["WRITTEN_WARNING", "Written warning"], ["FINAL_WARNING", "Final warning"], ["SUSPENSION", "Suspension"], ["OTHER", "Other"]];
const typeLabel = (t) => (TYPES.find(([v]) => v === t) || [t, t])[1];
const STATUS = { DRAFT: "Draft", ISSUED: "Issued", ACKNOWLEDGED: "Acknowledged", APPEALED: "Appealed", UPHELD: "Upheld after appeal", WITHDRAWN: "Withdrawn" };
const blank = { employeeId: "", type: "WRITTEN_WARNING", incidentDate: "", summary: "", action: "", validUntil: "", suspendedFrom: "", suspendedTo: "" };

/** Disciplinary records. You see the ones issued to you; HR also writes and decides them. Managers and colleagues never see any. */
export default function DisciplinarySection({ admin }) {
  const { show } = useToast();
  const [mine, setMine] = useState([]);
  const [all, setAll] = useState([]);
  const [people, setPeople] = useState([]);
  const [f, setF] = useState(blank);
  const [failed, setFailed] = useState(false);
  const [sep, setSep] = useState(null);
  const load = useCallback(async () => {
    let bad = false;
    try { setMine(await getMyDisciplinary()); } catch { bad = true; }
    if (admin) { try { setAll(await getDisciplinary()); } catch { bad = true; } }
    setFailed(bad);
  }, [admin]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { if (admin) Promise.resolve(getDisciplinarySettings()).then((x) => setSep(x?.requireSeparateIssuer ?? null)).catch(() => {}); }, [admin]);
  useEffect(() => { if (admin) listEmployees({ size: 100 }).then((r) => setPeople(r?.items || [])).catch(() => {}); }, [admin]);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  if (failed) return <section aria-label="Disciplinary records"><h3>Disciplinary records</h3><p role="alert">Couldn't load disciplinary records.</p><button className="btn" type="button" onClick={load}>Retry</button></section>;
  if (!admin && mine.length === 0) return null;
  return (
    <section aria-label="Disciplinary records">
      <h3>Disciplinary records</h3>
      {mine.length > 0 && <>
        <h4>Issued to you</h4>
        {mine.map((d) => (
          <article key={d.id} className="crm-panel">
            <p><strong>{typeLabel(d.type)}</strong> · {STATUS[d.status] || d.status} · incident on {d.incidentDate}</p>
            <p style={{ whiteSpace: "pre-wrap" }}>{d.summary}</p>
            <p><strong>Decision:</strong> {d.action}{d.validUntil ? ` (counts until ${d.validUntil})` : ""}</p>
            {d.appealStatement && <p className="muted">Your appeal: {d.appealStatement}</p>}
            {d.decisionReason && <p><strong>HR's reason:</strong> {d.decisionReason}</p>}
            {d.status === "ISSUED" && <button className="btn" type="button" onClick={() => run(() => acknowledgeDisciplinary(d.id), "Recorded that you received it.")}>I have received this</button>}
            {(d.status === "ISSUED" || d.status === "ACKNOWLEDGED") && <> <button className="btn" type="button" onClick={() => { const t = window.prompt("Why are you appealing?"); if (t) run(() => appealDisciplinary(d.id, t), "Appeal sent to HR."); }}>Appeal</button></>}
            {d.status === "ISSUED" && <p className="muted">Receiving it only confirms you have read it. It does not mean you agree.</p>}
          </article>))}
      </>}
      {admin && <>
        {sep !== null && <label><input type="checkbox" checked={sep} onChange={async (e) => { try { const r = await saveDisciplinarySettings({ requireSeparateIssuer: e.target.checked }); setSep(r.requireSeparateIssuer); show("Saved.", "success"); } catch (x) { show(errText(x, "Couldn't save."), "error"); } }} /> A different HR administrator must issue each record (turn off if you have only one)</label>}
        <form className="crm-panel acc-form-grid" aria-label="New disciplinary record" onSubmit={async (e) => { e.preventDefault(); if (await run(() => createDisciplinary({ ...f, validUntil: f.validUntil || null, suspendedFrom: f.type === "SUSPENSION" ? f.suspendedFrom : undefined, suspendedTo: f.type === "SUSPENSION" ? f.suspendedTo : undefined }), "Saved as a draft.")) setF(blank); }}>
          <label>Person<select required value={f.employeeId} onChange={(e) => setF({ ...f, employeeId: e.target.value })}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
          <label>Type<select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}>{TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
          {f.type === "SUSPENSION" && <><label>Suspended from<input type="date" required value={f.suspendedFrom} onChange={(e) => setF({ ...f, suspendedFrom: e.target.value })} /></label><label>Suspended until<input type="date" required value={f.suspendedTo} onChange={(e) => setF({ ...f, suspendedTo: e.target.value })} /></label></>}
          <label>Incident date<input type="date" required value={f.incidentDate} onChange={(e) => setF({ ...f, incidentDate: e.target.value })} /></label>
          <label>What happened<textarea required rows={3} maxLength={3000} value={f.summary} onChange={(e) => setF({ ...f, summary: e.target.value })} /></label>
          <label>What was decided<input required maxLength={500} value={f.action} onChange={(e) => setF({ ...f, action: e.target.value })} /></label>
          <label>Counts until (optional)<input type="date" value={f.validUntil} onChange={(e) => setF({ ...f, validUntil: e.target.value })} /></label>
          <button className="btn" type="submit">Save draft</button>
        </form>
        {all.length === 0 ? <p className="muted">No records.</p> : (
          <table className="crm-table"><thead><tr><th>Person</th><th>Type</th><th>Status</th><th>Incident</th><th /></tr></thead>
            <tbody>{all.map((d) => (
              <tr key={d.id}><td>{d.employeeName}</td><td>{typeLabel(d.type)}</td><td>{STATUS[d.status] || d.status}</td><td>{d.incidentDate}</td>
                <td>
                  {d.status === "DRAFT" && <><button className="btn" type="button" onClick={() => run(() => issueDisciplinary(d.id), "Issued. The person can now see it.")}>Issue</button> <button className="btn" type="button" onClick={() => run(() => discardDisciplinary(d.id), "Draft removed.")}>Discard</button></>}
                  {d.status === "APPEALED" && <><span className="muted">{d.appealStatement} </span><button className="btn" type="button" onClick={() => { const r = window.prompt("Reason for upholding"); if (r) run(() => decideDisciplinary(d.id, "UPHELD", r), "Upheld."); }}>Uphold</button> </>}
                  {["ISSUED", "ACKNOWLEDGED", "APPEALED"].includes(d.status) && <button className="btn" type="button" onClick={() => { const r = window.prompt("Reason for withdrawing"); if (r) run(() => decideDisciplinary(d.id, "WITHDRAWN", r), "Withdrawn."); }}>Withdraw</button>}
                </td></tr>))}
            </tbody></table>)}
      </>}
    </section>
  );
}
