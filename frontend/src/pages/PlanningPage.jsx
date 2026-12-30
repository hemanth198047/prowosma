import { useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import PlanningBudgets from "../components/PlanningBudgets";

const monthLabel = (ym) => { if (!ym) return ""; const [y, m] = ym.split("-"); return `${["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"][Number(m) - 1]} ${y}`; };
const MONTH_OPTIONS = ["January","February","March","April","May","June","July","August","September","October","November","December"].map((n, i) => [String(i + 1), n]);
const money = (v) => (v == null ? "-" : Number(v).toLocaleString(undefined, { maximumFractionDigits: 0 }));

/** Planning workspace. Plans are simulations kept apart from the books; actuals can be read from the posted ledger, and an approved plan can be published as the year's budget. */
export default function PlanningPage() {
  const [tab, setTab] = useState("plans");
  const [state, reload] = usePage(async () => ({ me: await api.plMe(), plans: await api.plPlans() }));
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  return (
    <Gate state={state} name="Planning" flag="planning" onRetry={reload}>{({ me, plans }) => (
      <div className="acc-page">
        <PageHeader title="Business planning" description="Plans, scenarios, forecasts and what-if analysis. Plans are simulations and never post to your accounts. Actuals for the rolling forecast can be typed in or read from the posted ledger, and an approved plan can be published as the year's budget and compared with the ledger." />
        <Tabs tabs={[["plans", "Plans"], ["budgets", "Budgets"], ["objectives", "Objectives"], ["initiatives", "Initiatives"], ["risks", "Risks"], ["swot", "SWOT"], ["market", "Market notes"]]} value={tab} onChange={setTab} />
        {tab === "plans" && <>
          {me.manager && <Form title="New plan" fields={[{ k: "name", label: "Name", req: true }, { k: "year", label: "Year", type: "number", req: true }, { k: "currency", label: "Currency", req: true, ph: "INR" }, { k: "startMonth", label: "Year starts in (blank: January, or the same as the earlier plan)", type: "select", options: MONTH_OPTIONS }, { k: "openingCash", label: "Cash at the start", type: "number" }, { k: "copyOf", label: "Start from an earlier plan (new version)", type: "select", options: plans.map((p) => [p.id, `${p.name} v${p.version}`]) }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.plCreate(b), "Plan created.")} />}
          <Table rows={plans} cols={[["name", "Plan"], ["year", "Year"], ["version", "Version"], ["status", "Status"], ["currency", "Currency"], ["openingCash", "Opening cash"]]} actions={(p) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(p.id)}>Open</button>} />
          {open && <PlanDetail id={open} manager={me.manager} close={() => { setOpen(null); reload(); }} />}
        </>}
        {tab === "budgets" && <PlanningBudgets manager={me.manager} />}
        {tab === "objectives" && <Items kind="OBJECTIVE" manager={me.manager} fields={[{ k: "title", label: "Objective", req: true }, { k: "targetValue", label: "Target", type: "number" }, { k: "currentValue", label: "Now", type: "number" }, { k: "unit", label: "Unit" }, { k: "owner", label: "Owner" }, { k: "dueOn", label: "Due", type: "date" }]} cols={[["title", "Objective"], ["currentValue", "Now"], ["targetValue", "Target"], ["unit", "Unit"], ["owner", "Owner"], ["dueOn", "Due"]]} />}
        {tab === "initiatives" && <Items kind="INITIATIVE" manager={me.manager} fields={[{ k: "title", label: "Initiative", req: true }, { k: "objectiveId", label: "Objective id (optional)" }, { k: "status", label: "Status", type: "select", options: [["PROPOSED", "Proposed"], ["ACTIVE", "Active"], ["ON_HOLD", "On hold"], ["DONE", "Done"], ["DROPPED", "Dropped"]] }, { k: "budget", label: "Budget", type: "number" }, { k: "owner", label: "Owner" }]} cols={[["title", "Initiative"], ["status", "Status"], ["budget", "Budget"], ["owner", "Owner"]]} />}
        {tab === "risks" && <Items kind="RISK" manager={me.manager} fields={[{ k: "title", label: "Risk", req: true }, { k: "likelihood", label: "Likelihood 1-5", type: "number", req: true }, { k: "impact", label: "Impact 1-5", type: "number", req: true }, { k: "mitigation", label: "Mitigation (needed when score is 15 or more)", type: "textarea" }, { k: "owner", label: "Owner" }, { k: "status", label: "Status", type: "select", options: [["OPEN", "Open"], ["MITIGATING", "Mitigating"], ["ACCEPTED", "Accepted"], ["CLOSED", "Closed"]] }]} cols={[["title", "Risk"], ["score", "Score"], ["status", "Status"], ["owner", "Owner"], ["mitigation", "Mitigation"]]} />}
        {tab === "swot" && <Items kind="SWOT" manager={me.manager} fields={[{ k: "title", label: "Point", req: true }, { k: "quadrant", label: "Where", type: "select", req: true, options: [["STRENGTH", "Strength"], ["WEAKNESS", "Weakness"], ["OPPORTUNITY", "Opportunity"], ["THREAT", "Threat"]] }, { k: "notes", label: "Notes", type: "textarea" }]} cols={[["quadrant", "Quadrant"], ["title", "Point"], ["notes", "Notes"]]} />}
        {tab === "market" && <Items kind="MARKET" manager={me.manager} fields={[{ k: "title", label: "Finding", req: true }, { k: "category", label: "Kind", type: "select", options: [["COMPETITOR", "Competitor"], ["SEGMENT", "Segment"], ["TREND", "Trend"], ["CUSTOMER", "Customer"], ["OTHER", "Other"]] }, { k: "notes", label: "Notes", type: "textarea" }]} cols={[["category", "Kind"], ["title", "Finding"], ["notes", "Notes"]]} />}
      </div>
    )}</Gate>
  );
}

function Items({ kind, fields, cols, manager }) {
  const [s, reload] = usePage(() => api.plItems(kind), [kind]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      {manager && <Form title="Add" fields={fields} submit="Save" busy={busy} onSubmit={(b) => run(() => api.plSaveItem(kind, null, b), "Saved.")} />}
      <Table rows={s.data || []} cols={cols} actions={(i) => manager && <button className="btn btn-secondary" type="button" onClick={() => window.confirm("Remove this?") && run(() => api.plDeleteItem(i.id), "Removed.")}>Remove</button>} />
    </div>
  );
}

function PlanDetail({ id, manager, close }) {
  const [state, reload] = usePage(() => api.plPlan(id), [id]);
  const [run, busy] = useRun(reload);
  const [sc, setSc] = useState("Base");
  const [res, setRes] = useState(null);
  const [extra, setExtra] = useState(null);
  const [note, setNote] = useState("");
  const p = state.data;
  if (!p) return <p role="status">Loading…</p>;
  const scenario = (p.scenarios || []).find((s) => s.name === sc) || p.scenarios[0];
  const draft = p.status === "DRAFT" && manager;
  const show = async (forecast) => setRes(await api.plResult(id, scenario.name, forecast));
  return (
    <div className="crm-panel">
      <h3>{p.name} v{p.version} ({p.status})</h3>
      <button className="btn btn-secondary" type="button" onClick={close}>Close</button>
      {p.returnNote && <p role="note">Sent back: {p.returnNote}</p>}
      <p>
        {draft && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.plAct(id, "submit"), "Submitted for approval.")}>Submit for approval</button>}
        {manager && p.status === "SUBMITTED" && <><button className="btn" type="button" disabled={busy} onClick={() => run(() => api.plAct(id, "approve"), "Approved and locked.")}>Approve</button><button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("Why send it back?"); if (note) run(() => api.plAct(id, "return", { note }), "Sent back."); }}>Send back</button></>}
      </p>
      {manager && p.status === "APPROVED" && <p><button className="btn" type="button" disabled={busy} onClick={() => run(() => api.plPublishBudget(id, scenario.name), `Scenario "${scenario.name}" published as the ${p.year} budget.`)}>Publish this scenario as the {p.year} budget</button> <button className="btn btn-secondary" type="button" onClick={async () => { try { setExtra({ variance: await api.plBudgetVariance(id) }); } catch (e) { setNote(e?.response?.data?.message || "No budget has been published for this year."); } }}>Budget against the ledger</button></p>}
      {note && <p role="alert">{note}</p>}
      <label>Scenario <select value={scenario.name} onChange={(e) => { setSc(e.target.value); setRes(null); setExtra(null); }}>{p.scenarios.map((s) => <option key={s.name}>{s.name}</option>)}</select></label>
      {draft && <button className="btn btn-secondary" type="button" onClick={() => { const name = window.prompt("Name of the new scenario (copies this one)"); if (name) run(() => api.plAddScenario(id, { name, copyFrom: scenario.name }), "Scenario added."); }}>New scenario</button>}
      {draft && <Form title="Drivers (numbers your lines can use)" fields={[{ k: "text", label: "One per line: name = value (for example customers = 120)", type: "textarea" }]} initial={{ text: Object.entries(scenario.drivers || {}).map(([k, v]) => `${k} = ${v}`).join("\n") }} key={scenario.name + "-drivers-" + JSON.stringify(scenario.drivers)} submit="Save drivers" busy={busy} resetOnOk={false}
        onSubmit={(b) => run(() => api.plDrivers(id, scenario.name, Object.fromEntries((b.text || "").split("\n").filter((l) => l.includes("=")).map((l) => { const [k, v] = l.split("="); return [k.trim(), v.trim()]; }))), "Saved.")} />}
      {draft && <Form title="Lines" fields={[{ k: "text", label: "One per line: TYPE | name | department | 12 comma-separated amounts   OR   TYPE | name | department | driverA * driverB | growth % per month | starts in month   OR   TYPE | name | department | = formula | | starts in month (formulas use drivers, month, + - * / brackets, min, max, abs, round and if, for example = customers * price * (1 + month * 0.02)). TYPE: REVENUE, EXPENSE, HIRING (amount is per person per month; add | headcount), CAPEX", type: "textarea" }]} initial={{ text: (scenario.lines || []).map((l) => { const hc = l.headcount ?? "", st = l.startMonth ?? ""; return [l.type, l.name, l.department || "", ...(l.formula ? [`= ${l.formula}`, "", st, hc] : l.monthly ? [l.monthly.join(","), hc, st] : [`${l.driverA}${l.driverB ? " * " + l.driverB : ""}`, l.growthPercent, st, hc])].join(" | "); }).join("\n") }} key={scenario.name + "-lines-" + JSON.stringify(scenario.lines)}submit="Save lines" busy={busy} resetOnOk={false}
        onSubmit={(b) => run(() => api.plLines(id, scenario.name, { lines: (b.text || "").split("\n").filter(Boolean).map((row, ix, rows) => { const [type, name, department, a, g, st, hc] = row.split("|").map((x) => x.trim()); const used = (rows.__used ||= new Set()); const at = (scenario.lines || []).findIndex((l, n) => !used.has(n) && l.type === type && l.name === name && (l.department || "") === (department || "")); if (at >= 0) used.add(at); const accounts = at >= 0 ? scenario.lines[at].accounts : undefined; const keep = accounts?.length ? { accounts } : {}; if (a.startsWith("=")) return { type, name, department, formula: a.slice(1).trim(), startMonth: st || "1", headcount: hc, ...keep }; if (a.includes(",")) return { type, name, department, monthly: a.split(",").map((x) => x.trim()), headcount: g, startMonth: st, ...keep }; const [driverA, driverB] = a.split("*").map((x) => x.trim()); return { type, name, department, driverA, driverB, growthPercent: g || "0", startMonth: st || "1", headcount: hc, ...keep }; }) }), "Saved.")} />}
      {draft && <Form title="Ledger accounts each line is read against" fields={[{ k: "text", label: "One per line: line name = account codes, comma separated (for example Sales = 4100, 4110). Revenue lines read income accounts; expense and hiring lines read expense accounts. An account can be on one line only.", type: "textarea" }]} submit="Save accounts" busy={busy} resetOnOk={false} initial={{ text: (scenario.lines || []).filter((l) => l.accounts?.length).map((l) => `${l.name} = ${l.accounts.join(", ")}`).join("\n") }} key={scenario.name + "-accounts-" + JSON.stringify((scenario.lines || []).map((l) => l.accounts))}
        onSubmit={(b) => { const map = Object.fromEntries((b.text || "").split("\n").filter((l) => l.includes("=")).map((l) => { const i = l.lastIndexOf("="); return [l.slice(0, i).trim(), l.slice(i + 1).split(",").map((x) => x.trim()).filter(Boolean)]; })); const names = (scenario.lines || []).map((l) => l.name); const bad = Object.keys(map).find((n) => !names.includes(n)); if (bad) { setNote(`There is no line called "${bad}".`); return false; } const twice = Object.keys(map).find((n) => names.filter((x) => x === n).length > 1); if (twice) { setNote(`More than one line is called "${twice}"; give them different names first.`); return false; } setNote(""); return run(() => api.plLines(id, scenario.name, { lines: (scenario.lines || []).map(({ accounts, ...l }) => (map[l.name]?.length ? { ...l, accounts: map[l.name] } : l)) }), "Saved."); }} />}
      {draft && <Form title="People in each department now (hiring lines add to them)" fields={[{ k: "text", label: "One per line: department = people", type: "textarea" }]} submit="Save team" busy={busy} resetOnOk={false} initial={{ text: Object.entries(scenario.team || {}).map(([k, v]) => `${k} = ${v}`).join("\n") }} key={scenario.name + "-team-" + JSON.stringify(scenario.team)}
        onSubmit={(b) => run(() => api.plTeam(id, scenario.name, Object.fromEntries((b.text || "").split("\n").filter((l) => l.includes("=")).map((l) => { const [k, v] = l.split("="); return [k.trim(), v.trim()]; }))), "Saved.")} />}
      {draft && <Form title="Break-even inputs" fields={[{ k: "fixedCostsPerMonth", label: "Fixed costs per month", type: "number", req: true }, { k: "variableCostPercent", label: "Variable cost as % of sales", type: "number", req: true }]} submit="Save" busy={busy} onSubmit={(b) => run(() => api.plBreakEven(id, scenario.name, b), "Saved.")} />}
      <p><button className="btn" type="button" onClick={() => show(false)}>Show the plan result</button> <button className="btn btn-secondary" type="button" onClick={() => show(true)}>Rolling forecast (uses typed actuals)</button> <button className="btn btn-secondary" type="button" onClick={async () => setExtra({ compare: await api.plCompare(id) })}>Compare scenarios</button>{manager && <> <button className="btn btn-secondary" type="button" onClick={async () => { setNote(""); try { setExtra({ lineActuals: await api.plLineActuals(id, scenario.name) }); } catch (e) { setNote(e?.response?.data?.message || "Could not read the lines from the ledger."); } }}>Lines against the ledger</button></>}{manager && <> <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { setNote(""); try { const r = await api.plActualsFromAccounting(id, {}); setNote(`Read from the ledger: ${r.filled.length ? "months " + r.filled.join(", ") : "no months"}.${r.keptTyped.length ? " Kept what was typed for " + r.keptTyped.join(", ") + "." : ""}${r.noActivity.length ? " Nothing posted in " + r.noActivity.join(", ") + "." : ""} Show the forecast again.`); reload(); } catch (e) { setNote(e?.response?.data?.message || "Couldn't read the ledger."); } }}>Read actuals from accounting</button></>}</p>
      {res && <>
        <Kv data={res} labels={{ revenue: "Revenue", expense: "Spending (with hiring and capital)", net: "Net", endingCash: "Cash at year end", cashRunsOutInMonth: "Cash runs out in month", averageMonthlyBurn: "Average monthly burn", runwayMonthsAtAverageBurn: "Runway (months, opening cash ÷ average burn)", breakEvenRevenuePerMonth: "Break-even sales per month" }} />
        <Table rows={res.months.map((m) => ({ ...m, id: m.month }))} cols={[["month", "Month", (m) => monthLabel(m.calendar) || m.month], ["revenue", "Revenue", (m) => money(m.revenue)], ["expense", "Spending", (m) => money(m.expense)], ["capex", "Capital", (m) => money(m.capex)], ["net", "Net", (m) => money(m.net)], ["cash", "Cash", (m) => money(m.cash)], ["actual", "Actual", (m) => (m.actual ? "Yes" : "")]]}
          actions={(m) => manager && <button className="btn btn-secondary" type="button" onClick={() => { const revenue = window.prompt(`Actual revenue for month ${m.month}`), expense = revenue !== null && window.prompt("Actual spending"); if (expense) run(() => api.plActual(id, m.month, { revenue, expense }), "Actual saved. Show the forecast again."); }}>Type actual</button>} />
        {res.departments?.length > 0 && <Table title="By department" rows={res.departments.map((x) => ({ ...x, id: x.department }))} cols={[["department", "Department"], ["revenue", "Revenue", (x) => money(x.revenue)], ["expense", "Spending (with hiring)", (x) => money(x.expense)], ["capex", "Capital", (x) => money(x.capex)], ["net", "Net", (x) => money(x.net)]]} />}
        {res.headcount?.length > 0 && <Table title="People by department (resource plan)" rows={res.headcount.map((x) => ({ ...x, id: x.department }))} cols={[["department", "Department"], ["start", "Month 1", (x) => x.months[0]], ["mid", "Month 6", (x) => x.months[5]], ["atYearEnd", "Month 12"]]} />}
        <Form title="What if a driver changes?" fields={[{ k: "driver", label: "Driver", type: "select", req: true, options: Object.keys(scenario.drivers || {}).map((k) => [k, k]) }, { k: "steps", label: "Changes in % (comma separated)", initial: "-20,-10,0,10,20" }]} submit="Calculate" resetOnOk={false} onSubmit={async (b) => { try { setExtra({ sens: await api.plSensitivity(id, scenario.name, b.driver, b.steps) }); return true; } catch { return false; } }} />
      </>}
      {extra?.compare && <Table title="Scenarios side by side" rows={extra.compare.map((x) => ({ ...x, id: x.scenario }))} cols={[["scenario", "Scenario"], ["revenue", "Revenue"], ["expense", "Spending"], ["net", "Net"], ["endingCash", "Cash at year end"], ["cashRunsOutInMonth", "Cash runs out"]]} />}
      {extra?.variance && <>
        <p>{extra.variance.fromThisPlan ? "This plan's" : "Another plan's"} budget for {extra.variance.year}: {extra.variance.budgetFrom}. Months that have not ended show the budget only.</p>
        <Table title="Budget against the ledger" rows={extra.variance.months.map((m) => ({ ...m, id: m.month }))} cols={[["month", "Month", (m) => monthLabel(m.calendar) || m.month], ["budgetRevenue", "Budget revenue", (m) => money(m.budgetRevenue)], ["actualRevenue", "Actual revenue", (m) => money(m.actualRevenue)], ["revenueVariance", "Difference", (m) => money(m.revenueVariance)], ["budgetExpense", "Budget spending", (m) => money(m.budgetExpense)], ["actualExpense", "Actual spending", (m) => money(m.actualExpense)], ["expenseVariance", "Difference", (m) => money(m.expenseVariance)]]} />
      </>}
      {extra?.lineActuals && <>
        {extra.lineActuals.lines.map((l) => <Table key={l.name} title={`${l.name} (accounts ${l.accounts.join(", ")}): plan ${money(l.planTotal)}, ledger ${money(l.actualTotal)}, difference ${money(l.variance)}`} rows={l.months.map((m) => ({ ...m, id: m.month }))} cols={[["month", "Month", (m) => monthLabel(m.calendar) || m.month], ["plan", "Plan", (m) => money(m.plan)], ["actual", "Ledger", (m) => money(m.actual)], ["variance", "Difference", (m) => money(m.variance)]]} />)}
        <p>In the ledger but on no line: revenue {money(extra.lineActuals.notOnAnyLine.revenue)}, spending {money(extra.lineActuals.notOnAnyLine.expense)}. Only months that have ended are read.</p>
      </>}
      {extra?.sens && <Table title="Sensitivity" rows={extra.sens.map((x) => ({ ...x, id: x.changePercent }))} cols={[["changePercent", "Change %"], ["driverValue", "Driver value"], ["net", "Net"], ["difference", "Difference from now"]]} />}
      {res && <Bars title="Cash by month" data={Object.fromEntries(res.months.map((m) => [`M${m.month}`, Number(m.cash)]))} />}
    </div>
  );
}
