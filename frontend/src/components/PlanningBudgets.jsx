import { useEffect, useState } from "react";
import { Form, Gate, Kv, Table, usePage, useRun } from "./OpsKit";
import * as api from "../api/ops";
import { getAccounts } from "../api/accounting";

const money = (v) => (v == null ? "-" : Number(v).toLocaleString(undefined, { maximumFractionDigits: 2 }));
const STEPS = { DRAFT: [["submit", "Submit"]], RETURNED: [["submit", "Submit again"]], SUBMITTED: [["validate", "Validate (finance)"], ["return", "Return"]], VALIDATED: [["approve", "Approve and make baseline"], ["return", "Return"]] };

/** Budgets by account, department, cost centre, project and item, with versions, a submit / validate / approve workflow, variance and alerts (PLN-010). */
export default function PlanningBudgets({ manager }) {
  const [state, reload] = usePage(async () => ({ budgets: await api.bdList() }));
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  return (
    <Gate state={state} name="Budgets" flag="planning" onRetry={reload}>{({ budgets }) => open ? <BudgetDetail id={open} manager={manager} onBack={() => { setOpen(null); reload(); }} /> : (
      <div>
        <p className="crm-muted">A budget is annual or rolling. Each version holds lines by account with a department or cost centre. A department owner submits, finance validates and an authorised approver approves, which makes that version the one baseline. Changes after approval are a new version.</p>
        {manager && <Form title="New budget" submit="Create budget" busy={busy} onSubmit={(b) => run(() => api.bdCreate(b), "Budget created.")}
          fields={[{ k: "name", label: "Name", req: true }, { k: "type", label: "Type", type: "select", options: [["ANNUAL", "Annual"], ["ROLLING", "Rolling"]] }, { k: "year", label: "Year (annual)", type: "number" }, { k: "startMonth", label: "First month YYYY-MM (rolling)" }, { k: "months", label: "Months (rolling)", type: "number" }, { k: "legalEntity", label: "Legal entity" }, { k: "basis", label: "Actuals basis", type: "select", options: [["ACCRUAL", "Accrual (default)"], ["CASH", "Cash (needs accountant confirmation)"]] }]} />}
        <Table title="Budgets" rows={budgets} cols={[["name", "Budget"], ["type", "Type"], ["startMonth", "From"], ["legalEntity", "Legal entity"], ["basis", "Basis"], ["effectiveVersion", "Baseline version"], ["versionCount", "Versions"]]}
          actions={(b) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(b.id)}>Open</button>} />
      </div>
    )}</Gate>
  );
}

function BudgetDetail({ id, manager, onBack }) {
  const [state, reload] = usePage(async () => ({ b: await api.bdGet(id), accounts: (await getAccounts(true)).filter((a) => !a.group && ["INCOME", "EXPENSE"].includes(a.rootType)) }), [id]);
  const [run, busy] = useRun(reload);
  const [vid, setVid] = useState(null);
  const [variance, setVariance] = useState(null);
  const [err, setErr] = useState("");
  async function showVariance() { setErr(""); try { setVariance(await api.bdVariance(id)); } catch (e) { setVariance(null); setErr(e?.response?.data?.message || "Couldn't load the variance."); } }
  return (
    <Gate state={state} name="Budget" flag="planning" onRetry={reload}>{({ b, accounts }) => (
      <div>
        <button className="btn btn-secondary" type="button" onClick={onBack}>Back to budgets</button>
        <h3>{b.name}</h3>
        <Kv data={{ type: b.type, startMonth: b.startMonth, legalEntity: b.legalEntity, basis: b.basis, currency: b.currency, effectiveVersion: b.effectiveVersion ?? "none yet" }} labels={{ type: "Type", startMonth: "From", legalEntity: "Legal entity", basis: "Actuals basis", currency: "Currency", effectiveVersion: "Baseline version" }} />
        {b.basisNote && <p role="note" className="crm-muted">{b.basisNote}</p>}
        <Table title="Versions" rows={b.versions} cols={[["version", "Version"], ["scenario", "Scenario"], ["status", "Status"], ["totalIncome", "Income", (v) => money(v.totalIncome)], ["totalExpense", "Spending", (v) => money(v.totalExpense)], ["changeNote", "Change note"], ["returnReason", "Returned because"]]}
          actions={(v) => <>
            <button className="btn btn-secondary" type="button" onClick={() => setVid(v.id)}>Lines</button>{" "}
            {(STEPS[v.status] || []).map(([step, label]) => <button key={step} className="btn btn-secondary" type="button" disabled={busy} onClick={() => {
              if (step === "return") { const reason = window.prompt("Why is it being returned?"); if (reason) run(() => api.bdStep(id, v.id, "return", { reason }), "Returned."); }
              else run(() => api.bdStep(id, v.id, step), `${label}: done.`);
            }}>{label}</button>)}
          </>} />
        <Form title="New version" submit="Start version" busy={busy} onSubmit={(f) => run(() => api.bdNewVersion(id, f), "Version started.")}
          fields={[{ k: "scenario", label: "Scenario name" }, { k: "copyFrom", label: "Copy lines from version id (optional)" }, { k: "changeNote", label: "What changes (needed when copying an approved version)" }]} />
        {manager && <Form title="Budget settings" submit="Save settings" busy={busy} onSubmit={(f) => { const body = {}; if (f.dept && f.owner) body.owners = { ...(b.owners || {}), [f.dept]: f.owner }; if (f.alertPercent) body.alertPercent = f.alertPercent; return run(() => api.bdSettings(id, body), "Settings saved."); }}
          fields={[{ k: "dept", label: "Department" }, { k: "owner", label: "Owner e-mail" }, { k: "alertPercent", label: "Alert when variance is beyond (%)", type: "number" }]} />}
        {b.owners && Object.keys(b.owners).length > 0 && <Kv data={b.owners} labels={Object.fromEntries(Object.keys(b.owners).map((k) => [k, `Owner of ${k}`]))} />}
        {vid && <VersionLines budgetId={id} vid={vid} accounts={accounts} busy={busy} run={run} onClose={() => setVid(null)} />}
        <div className="crm-toolbar"><button className="btn btn-primary" type="button" onClick={showVariance}>Show variance against actuals</button></div>
        {err && <p role="alert" className="crm-error">{err}</p>}
        {variance && <>
          {variance.basisNote && <p role="note" className="crm-muted">{variance.basisNote}</p>}
          <p className="crm-muted">{variance.dimensions}</p>
          <Table title={`Baseline v${variance.version}: ${variance.monthsCompared} months compared, alert beyond ${variance.alertPercent}%`} rows={variance.rows.map((r) => ({ ...r, id: r.accountId }))}
            cols={[["accountCode", "Account", (r) => `${r.accountCode} ${r.accountName}`], ["budget", "Budget", (r) => money(r.budget)], ["actual", "Actual", (r) => money(r.actual)], ["variance", "Variance", (r) => money(r.variance)], ["variancePercent", "%"], ["alert", "Alert", (r) => (r.alert ? (r.unfavourable ? "Unfavourable" : "Favourable") : "")]]} />
        </>}
      </div>
    )}</Gate>
  );
}

function VersionLines({ budgetId, vid, accounts, busy, run, onClose }) {
  const [v, setV] = useState(null);
  const [err, setErr] = useState("");
  const load = async () => { try { setV(await api.bdVersion(budgetId, vid)); } catch { setErr("Couldn't load the version."); } };
  useEffect(() => { load(); }, [vid]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!v) return <p>{err || "Loading…"}</p>;
  const editable = ["DRAFT", "RETURNED"].includes(v.status);
  const n = v.monthsCount;
  return (
    <section className="crm-panel" aria-label="Version lines">
      <h4>Version {v.version} · {v.scenario} · {v.status}</h4>
      <Table rows={v.lines} cols={[["accountCode", "Account", (l) => `${l.accountCode} ${l.accountName}`], ["department", "Department"], ["costCentre", "Cost centre"], ["project", "Project"], ["item", "Item"], ["total", "Total", (l) => money(l.amounts.reduce((s, x) => s + Number(x), 0))], ["driver", "Driver", (l) => (l.driver ? `${l.driver.name} × ${l.driver.rate}` : "")]]} empty="No lines yet." />
      {editable && <Form title="Set lines for a department" submit="Replace this department's lines" busy={busy}
        onSubmit={async (f) => {
          const amounts = f.monthly ? f.monthly.split(",").map((x) => x.trim()) : Array(n).fill(f.flat || "0");
          if (amounts.length !== n) { setErr(`Enter ${n} comma-separated amounts, or one flat monthly amount.`); return false; }
          setErr("");
          const keep = v.lines.filter((l) => l.department === f.department).map((l) => ({ accountId: l.accountId, costCentre: l.costCentre, project: l.project, item: l.item, amounts: l.amounts, driver: l.driver }));
          const ok = await run(() => api.bdLines(budgetId, vid, { department: f.department, lines: [...keep, { accountId: f.accountId, costCentre: f.costCentre, project: f.project, item: f.item, amounts }] }), "Lines saved.");
          if (ok !== false) load();
          return ok;
        }}
        fields={[{ k: "department", label: "Department", req: true }, { k: "accountId", label: "Account", type: "select", req: true, options: accounts.map((a) => [a.id, `${a.code} · ${a.name}`]) }, { k: "costCentre", label: "Cost centre" }, { k: "project", label: "Project" }, { k: "item", label: "Item" }, { k: "flat", label: "Same amount every month" }, { k: "monthly", label: `Or ${n} amounts separated by commas` }]} />}
      {err && <p role="alert" className="crm-error">{err}</p>}
      <button className="btn btn-secondary" type="button" onClick={onClose}>Close lines</button>
    </section>
  );
}
