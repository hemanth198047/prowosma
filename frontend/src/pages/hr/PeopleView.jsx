import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getHeadcountPlans, getRecognitions, getTeams, giveRecognition, listEmployees, saveTeam, setHeadcountPlan, setTeamMember } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import PromotionProposalsSection from "./PromotionProposalsSection";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const BADGES = [["THANKS", "Thanks"], ["TEAMWORK", "Teamwork"], ["INNOVATION", "Innovation"], ["CUSTOMER_FIRST", "Customer first"], ["ABOVE_AND_BEYOND", "Above and beyond"]];

/** Teams that cut across departments, peer recognition, and (for HR) headcount plans against actual people. */
export default function PeopleView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [teams, setTeams] = useState(null);
  const [feed, setFeed] = useState([]);
  const [people, setPeople] = useState([]);
  const [plans, setPlans] = useState([]);
  const [year, setYear] = useState(new Date().getFullYear());
  const [cur, setCur] = useState("");
  const [tf, setTf] = useState({ name: "", description: "" });
  const [rf, setRf] = useState({ toId: "", badge: "THANKS", message: "" });
  const [pick, setPick] = useState({});
  const load = useCallback(async () => {
    try {
      setTeams(await getTeams()); setFeed(await getRecognitions()); setPeople((await listEmployees({ size: 100 })).items || []);
      if (admin) setPlans(await getHeadcountPlans(year));
    } catch { setTeams(false); }
  }, [admin, year]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  if (teams === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load this page.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!teams) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      <PromotionProposalsSection admin={admin} />
      <section>
        <h3>Teams</h3>
        {admin && <form className="crm-panel acc-form-grid" aria-label="New team" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveTeam(null, tf), "Team created.")) setTf({ name: "", description: "" }); }}>
          <label>Name<input required maxLength={80} value={tf.name} onChange={(e) => setTf({ ...tf, name: e.target.value })} /></label>
          <label>Description<input maxLength={300} value={tf.description} onChange={(e) => setTf({ ...tf, description: e.target.value })} /></label>
          <button className="btn" type="submit">Create team</button>
        </form>}
        {teams.length === 0 ? <p className="muted">No teams yet.</p> : teams.map((t) => (
          <article key={t.id} className="crm-panel">
            <h4>{t.name}{t.mine ? " (you are in this team)" : ""}</h4>
            <p className="muted">{t.description}{t.lead ? ` Lead: ${t.lead}.` : ""}</p>
            <ul>{t.members.map((m) => <li key={m.id}>{m.name}{admin && <>{" "}<button className="btn" type="button" aria-label={`Remove ${m.name} from ${t.name}`} onClick={() => run(() => setTeamMember(t.id, m.id, false), "Removed.")}>Remove</button></>}</li>)}</ul>
            {admin && <p><select aria-label={`Add to ${t.name}`} value={pick[t.id] || ""} onChange={(e) => setPick({ ...pick, [t.id]: e.target.value })}><option value="">Add a person…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select>{" "}
              <button className="btn" type="button" disabled={!pick[t.id]} onClick={() => run(() => setTeamMember(t.id, pick[t.id], true), "Added.")}>Add</button></p>}
          </article>))}
      </section>
      <section>
        <h3>Recognition</h3>
        <form className="crm-panel acc-form-grid" aria-label="Recognise someone" onSubmit={async (e) => { e.preventDefault(); if (await run(() => giveRecognition(rf), "Sent.")) setRf({ ...rf, message: "" }); }}>
          <label>Who<select required value={rf.toId} onChange={(e) => setRf({ ...rf, toId: e.target.value })}><option value="">Choose…</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
          <label>Badge<select value={rf.badge} onChange={(e) => setRf({ ...rf, badge: e.target.value })}>{BADGES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
          <label>Why<input required maxLength={500} value={rf.message} onChange={(e) => setRf({ ...rf, message: e.target.value })} /></label>
          <button className="btn" type="submit">Send</button>
        </form>
        {feed.length === 0 ? <p className="muted">Nothing yet.</p> : <ul>{feed.map((r) => <li key={r.id}>{r.from} recognised {r.to} ({BADGES.find(([v]) => v === r.badge)?.[1]}): {r.message}</li>)}</ul>}
      </section>
      {admin && <section>
        <h3>Headcount plan</h3>
        <label>Year<input type="number" value={year} onChange={(e) => setYear(Number(e.target.value))} /></label>
        <label>Budget currency<input aria-label="Budget currency" maxLength={3} value={cur} onChange={(e) => setCur(e.target.value.toUpperCase())} placeholder="INR" /></label>
        <table className="crm-table"><thead><tr><th>Department</th><th className="acc-num">Planned</th><th className="acc-num">Actual</th><th className="acc-num">Gap</th><th className="acc-num">Yearly budget</th>{plans.some((p) => p.basicRunRate !== undefined) && <th className="acc-num">Basic pay now (yearly)</th>}{plans.some((p) => p.budgetLeftAfterBasic !== undefined) && <th className="acc-num">Budget left</th>}</tr></thead>
          <tbody>{plans.map((p) => <tr key={p.departmentId}><td>{p.department}</td>
            <td className="acc-num"><input aria-label={`Planned for ${p.department}`} type="number" min={0} defaultValue={p.planned ?? ""} key={`${p.departmentId}-${year}-${p.planned}`} onBlur={(e) => { if (e.target.value !== "" && Number(e.target.value) !== p.planned) run(() => setHeadcountPlan({ departmentId: p.departmentId, year, plannedHeads: e.target.value }), "Plan saved."); }} /></td>
            <td className="acc-num">{p.actual}</td><td className="acc-num">{p.gap ?? ""}</td>
            <td className="acc-num"><input aria-label={`Budget for ${p.department}`} inputMode="decimal" defaultValue={p.annualBudget ?? ""} key={`b-${p.departmentId}-${year}-${p.annualBudget}`} onBlur={(e) => { const v = e.target.value.trim(); if (v !== String(p.annualBudget ?? "")) { if (p.planned == null) { show("Set the planned number of people first.", "error"); return; } if (v !== "" && !p.budgetCurrency && !/^[A-Z]{3}$/.test(cur)) { show("Enter the budget currency (three letters) first.", "error"); return; } run(() => setHeadcountPlan({ departmentId: p.departmentId, year, plannedHeads: p.planned ?? 0, annualBudget: v === "" ? null : v, budgetCurrency: p.budgetCurrency || cur }), "Budget saved."); } }} />{p.budgetCurrency ? ` ${p.budgetCurrency}` : ""}</td>
            {plans.some((x) => x.basicRunRate !== undefined) && <td className="acc-num">{p.basicRunRate !== undefined ? `${p.basicRunRate} ${p.runRateCurrency}${p.unpricedPeople ? ` (${p.unpricedPeople} without pay set up)` : ""}` : ""}</td>}
            {plans.some((x) => x.budgetLeftAfterBasic !== undefined) && <td className="acc-num">{p.budgetLeftAfterBasic ?? ""}</td>}</tr>)}</tbody></table>
        <p className="muted">Basic pay is 12 times today's monthly basic and leaves out allowances, bonuses and employer costs. Only payroll administrators see it.</p>
      </section>}
    </div>
  );
}
