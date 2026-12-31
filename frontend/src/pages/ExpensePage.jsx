import { useEffect, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, asCsvDownload, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import { getAccounts } from "../api/accounting";

const STATUS_HELP = { DRAFT: "Draft", SUBMITTED: "Waiting for approval", L1_APPROVED: "Waiting for second approval", APPROVED: "Approved, not paid", REJECTED: "Rejected", PAID: "Paid", CANCELLED: "Cancelled" };

/** Expense claims, advances, travel and card statements. Nothing is posted to accounting or payroll from here. */
export default function ExpensePage() {
  const [tab, setTab] = useState("claims");
  const [openId, setOpenId] = useState(null);
  const [state, reload] = usePage(async () => {
    const me = await api.expMe();
    const [policy, claims, advances, trips, budgets] = await Promise.all([api.expPolicy(), api.expClaims(me.manager ? "all" : "mine"), api.expAdvances(me.manager ? "all" : "mine"), api.expTrips(me.manager ? "all" : "mine"), api.expBudgets()]);
    return { me, policy, claims, advances, trips, budgets };
  });
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Expenses" flag="expense" onRetry={reload}>{({ me, policy, claims, advances, trips, budgets }) => {
      const cats = (policy.categories || []).map((c) => [c.code, c.name]);
      const tabs = [["claims", "Claims"], ["advances", "Advances"], ["travel", "Travel"], ...(me.manager ? [["cards", "Card statement"], ["policy", "Policy"], ["reports", "Reports"]] : [])];
      return (
        <div className="acc-page">
          <PageHeader title="Expenses and travel" description={`Totals, limits and posting are in ${policy.currency}. A line in another currency is converted with a dated, sourced rate and keeps its original amount. Receipts are attached from the file library and can be read locally into suggestions that you check; nothing is filled in for you. A paid claim can be posted to accounting from its row (once the accounts are chosen under Policy); nothing goes to payroll.`} />
          <Tabs tabs={tabs} value={tab} onChange={setTab} />
          {tab === "claims" && <>
            <Form title="New claim" fields={[{ k: "title", label: "What is it for", req: true, max: 150 }]} submit="Start a claim" busy={busy} onSubmit={async (b) => { const r = await run(() => api.expNewClaim(b), "Claim started."); if (r && r.id) setOpenId(r.id); return !!r; }} />
            {openId && <ClaimPanel id={openId} policy={policy} cats={cats} me={me} run={run} busy={busy} onClose={() => setOpenId(null)} />}
            <Table title={me.manager ? "All claims" : "My claims"} rows={claims} cols={[["number", "Number"], ["employee", "Person"], ["title", "For"], ["total", "Total"], ["status", "Status", (r) => STATUS_HELP[r.status] || r.status], ["flags", "Policy flags"]]}
              actions={(r) => <>
                <button className="btn btn-secondary" type="button" onClick={() => setOpenId(r.id)}>Open</button>
                {me.manager && ["SUBMITTED", "L1_APPROVED"].includes(r.status) && <>
                  <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expClaimAction(r.id, "approve"), "Approved.")}>Approve</button>
                  <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("Reason for rejecting?"); if (note) run(() => api.expClaimAction(r.id, "reject", { note }), "Rejected."); }}>Reject</button>
                  <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("What should be fixed?"); if (note) run(() => api.expClaimAction(r.id, "return", { note }), "Sent back."); }}>Return</button>
                </>}
                {me.manager && r.status === "APPROVED" && <button className="btn" type="button" disabled={busy} onClick={() => { const paymentRef = window.prompt("Payment reference (for example the bank transfer number)?"); if (paymentRef) run(() => api.expClaimAction(r.id, "paid", { paymentRef }), "Marked paid."); }}>Mark paid</button>}
                {me.manager && r.status === "PAID" && r.entryId && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reason = window.prompt("Why is this being taken out of the books?"); if (reason && reason.trim()) run(() => api.expUnpostClaim(r.id, reason.trim()), "Taken out of the books. You can post it again."); }}>Take out of the books</button>}
                {me.manager && r.status === "PAID" && !r.entryId && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.expPostClaim(r.id), "Posted to accounting.")}>Post to accounting</button>}
                {r.entryId && <span className="muted">In the books: {r.entryLabel}</span>}
              </>} />
            {me.manager && <button className="btn btn-secondary" type="button" onClick={async () => asCsvDownload("approved-unpaid-claims.csv", await api.expPayableCsv())}>Download approved, unpaid claims (CSV)</button>}
          </>}
          {tab === "advances" && <>
            <Form title="Request an advance" fields={[{ k: "amount", label: "Amount", type: "number", req: true }, { k: "purpose", label: "Purpose", req: true, max: 300 }]} submit="Request advance" busy={busy} onSubmit={(b) => run(() => api.expNewAdvance(b), "Advance requested.")} />
            <Table title="Advances" rows={advances} cols={[["number", "Number"], ["employee", "Person"], ["purpose", "Purpose"], ["amount", "Amount"], ["settled", "Settled"], ["status", "Status"]]}
              actions={(r) => me.manager && <>
                {r.status === "REQUESTED" && <><button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expAdvanceAction(r.id, "approve"), "Approved.")}>Approve</button>
                  <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("Reason?"); if (note) run(() => api.expAdvanceAction(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
                {r.status === "APPROVED" && <button className="btn" type="button" disabled={busy} onClick={() => { const paymentRef = window.prompt("Payment reference?"); if (paymentRef) run(() => api.expAdvanceAction(r.id, "issue", { paymentRef }), "Recorded as issued."); }}>Record issued</button>}
                {r.status === "ISSUED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const claimId = window.prompt("Claim id (open the claim to see it) to settle against?"); if (claimId) run(() => api.expAdvanceAction(r.id, "settle", { claimId }), "Settled."); }}>Settle against a claim</button>}
              </>} />
          </>}
          {tab === "travel" && <>
            <Form title="Travel request" fields={[{ k: "destination", label: "Destination", req: true }, { k: "purpose", label: "Purpose", req: true }, { k: "from", label: "Leaving", type: "date", req: true }, { k: "to", label: "Returning", type: "date", req: true },
              { k: "budgetCode", label: "Budget", type: "select", options: budgets.map((b) => [b.code, `${b.code} (${b.remaining} left)`]) }, { k: "transport", label: "Transport estimate", type: "number" }, { k: "lodging", label: "Lodging estimate", type: "number" }, { k: "meals", label: "Meals estimate", type: "number" }, { k: "links", label: "Booking links, one per line: label,https://address (nothing is bought from here)", type: "textarea" }]}
              submit="Request trip" busy={busy} onSubmit={(b) => { const estimates = ["transport", "lodging", "meals"].filter((k) => Number(b[k]) > 0).map((k) => ({ type: k.toUpperCase(), amount: b[k] })); return run(() => api.expNewTrip({ destination: b.destination, purpose: b.purpose, from: b.from, to: b.to, budgetCode: b.budgetCode, estimates, links: String(b.links || "").split("\n").filter((x) => x.trim()).map((x) => { const i = x.indexOf(","); return i < 0 ? { label: "Link", url: x.trim() } : { label: x.slice(0, i).trim(), url: x.slice(i + 1).trim() }; }) }), "Trip requested."); }} />
            <Table title="Trips" rows={trips.map((t) => ({ ...t, linkText: (t.links || []).map((l) => `${l.label}: ${l.url}`).join("; "), booked: (t.bookings || []).map((b) => b.reference).join(", ") }))} cols={[["number", "Number"], ["employee", "Person"], ["destination", "Where"], ["from", "From"], ["to", "To"], ["estimate", "Estimate"], ["budgetCode", "Budget"], ["linkText", "Links"], ["booked", "Booking"], ["status", "Status"]]}
              actions={(r) => <>
                {r.status === "APPROVED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reference = window.prompt("Booking reference from the airline, hotel or agent (the booking itself is made outside Prowosma)"); if (reference) run(() => api.expTripBooking(r.id, { reference }), "Booking reference recorded."); }}>Record booking</button>}
                {me.manager && r.status === "SUBMITTED" && <><button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expTripAction(r.id, "approve", { note: window.prompt("Note (needed with at least 20 characters if over budget)") || "" }), "Approved.")}>Approve</button>
                  <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("Reason?"); if (note) run(() => api.expTripAction(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
                {r.status === "APPROVED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.expTripAction(r.id, "complete"), "Trip completed.")}>Mark completed</button>}
              </>} />
            {me.manager && <><Form title="Travel budget" fields={[{ k: "code", label: "Code", req: true }, { k: "name", label: "Name", req: true }, { k: "amount", label: "Amount", type: "number", req: true }, { k: "from", label: "From", type: "date", req: true }, { k: "to", label: "To", type: "date", req: true }]} submit="Add budget" busy={busy} onSubmit={(b) => run(() => api.expNewBudget(b), "Budget added.")} />
              <Table title="Budgets" rows={budgets} cols={[["code", "Code"], ["name", "Name"], ["amount", "Amount"], ["committed", "Committed by approved trips"], ["remaining", "Remaining"]]} /></>}
          </>}
          {tab === "cards" && me.manager && <CardTab run={run} busy={busy} />}
          {tab === "policy" && me.manager && <PolicyTab policy={policy} run={run} busy={busy} />}
          {tab === "reports" && me.manager && <ReportsTab />}
        </div>
      );
    }}</Gate>
  );
}

function ClaimPanel({ id, policy, cats, me, run, busy, onClose }) {
  const [state, reload] = usePage(() => api.expClaim(id), [id]);
  const [kind, setKind] = useState("EXPENSE");
  const [reading, setReading] = useState(null);
  const [run2] = useRun(reload);
  if (!state.data) return <div className="crm-panel">Loading claim…</div>;
  const c = state.data;
  const mine = c.employee === undefined || c.status === "DRAFT";
  const fieldsFor = {
    EXPENSE: [{ k: "date", label: "Date", type: "date", req: true }, { k: "categoryCode", label: "Category", type: "select", req: true, options: cats }, { k: "merchant", label: "Merchant", req: true }, { k: "amount", label: "Amount", type: "number", req: true }, { k: "currency", label: `Currency if not ${policy.currency || "the claim currency"} (blank = same)` }, { k: "rate", label: "Rate to claim currency (blank = Accounting rate)", type: "number" }, { k: "rateDate", label: "Rate date", type: "date" }, { k: "rateSource", label: "Rate source (needed with a typed rate)" }, { k: "receiptRef", label: "Receipt (file id)" }, { k: "note", label: "Note" }, { k: "billable", label: "Billable", type: "checkbox" }, { k: "billTo", label: "Bill to" }, { k: "projectId", label: "Project" }, { k: "departmentId", label: "Department" }],
    MILEAGE: [{ k: "date", label: "Date", type: "date", req: true }, { k: "from", label: "From", req: true }, { k: "to", label: "To", req: true }, { k: "distanceKm", label: "Distance (km)", type: "number", req: true }, { k: "note", label: "Note" }],
    PERDIEM: [{ k: "date", label: "Start date", type: "date", req: true }, { k: "rateCode", label: "Rate", type: "select", req: true, options: (policy.perDiem || []).map((r) => [r.code, `${r.code} (${r.perDay}/day)`]) }, { k: "days", label: "Days", type: "number", req: true }],
  }[kind];
  return (
    <div className="crm-panel" style={{ margin: "12px 0" }}>
      <h3>{c.number}: {c.title} <button className="btn btn-secondary" type="button" onClick={onClose}>Close</button></h3>
      <Kv data={c} labels={{ status: "Status", total: "Total", advanceApplied: "Advance applied", paymentRef: "Paid with reference" }} />
      {(c.flags || []).length > 0 && <ul aria-label="Policy flags">{c.flags.map((f, i) => <li key={i}><strong>{f.code}</strong>: {f.message}</li>)}</ul>}
      <Table rows={(c.lines || []).map((l) => ({ ...l, original: l.originalCurrency ? `${l.originalAmount} ${l.originalCurrency} at ${l.rate} (${l.rateSource}, ${l.rateDate})` : "" }))} cols={[["date", "Date"], ["kind", "Kind"], ["merchant", "What"], ["categoryCode", "Category"], ["amount", "Amount"], ["original", "Original"], ["billable", "Billable"]]} actions={(l) => c.status === "DRAFT" && <button className="btn btn-secondary" type="button" onClick={() => run2(() => api.expRemoveLine(id, l.id), "Line removed.")}>Remove</button>} empty="No lines yet." />
      {c.status === "DRAFT" && <>
        <Tabs tabs={[["EXPENSE", "Expense"], ["MILEAGE", "Mileage"], ["PERDIEM", "Per diem"]]} value={kind} onChange={setKind} />
        <Form key={kind} title="Add line" fields={fieldsFor} submit="Add line" busy={busy} onSubmit={(b) => run2(() => api.expAddLine(id, { ...b, kind, ...(kind === "EXPENSE" && reading && b.receiptRef === reading.fileId ? { receiptReadId: reading.readId } : {}) }), "Line added.")} />
        {kind === "EXPENSE" && <ReceiptReader reading={reading} setReading={setReading} />}
        <button className="btn" type="button" disabled={busy} onClick={() => run2(() => api.expClaimAction(id, "submit"), "Submitted for approval.")}>Submit claim</button>
      </>}
      {["DRAFT", "SUBMITTED"].includes(c.status) && mine && <button className="btn btn-secondary" type="button" onClick={() => run2(() => api.expClaimAction(id, "cancel"), "Cancelled.")}>Cancel claim</button>}
      <Table title="History" rows={c.history} cols={[["at", "When"], ["by", "Who"], ["action", "What"], ["note", "Note"]]} />
    </div>
  );
}

/** Reads a receipt that is already in Files with the local reader and shows suggestions with how sure it is. Nothing is added to the claim from here. */
function ReceiptReader({ reading, setReading }) {
  const [fileId, setFileId] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const read = async () => {
    setErr(""); setBusy(true);
    try { setReading(await api.expReadReceipt(fileId.trim())); }
    catch (e) { setReading(null); setErr(e?.response?.data?.message || "This receipt could not be read. Type the details in by hand."); }
    finally { setBusy(false); }
  };
  const fields = reading ? [["amount", "Amount"], ["currency", "Currency"], ["date", "Date"], ["merchant", "Merchant"]] : [];
  return (
    <div aria-label="Receipt reader">
      <h4>Read a receipt</h4>
      <p>Put the receipt in Files, paste its file id here and read it. The result is a suggestion only: check each value and type it into the line yourself. Use the same file id in the line's Receipt field to keep a record of what you changed.</p>
      <input aria-label="Receipt file id" value={fileId} onChange={(e) => setFileId(e.target.value)} />
      <button className="btn btn-secondary" type="button" disabled={busy || !fileId.trim()} onClick={read}>Read receipt</button>
      {err && <p role="alert">{err}</p>}
      {reading && <>
        {reading.needsReview && <p role="status"><strong>Please review:</strong> at least one value is uncertain.</p>}
        <ul aria-label="Receipt suggestions">{fields.map(([k, label]) => { const f = reading.suggestion?.[k]; return <li key={k}>{label}: <strong>{f?.value ?? "not found"}</strong> ({(f?.confidence || "LOW").toLowerCase()} confidence){f?.note ? `. ${f.note}` : ""}</li>; })}</ul>
      </>}
    </div>
  );
}

function CardTab({ run, busy }) {
  const [state, reload] = usePage(() => api.expCardLines("UNMATCHED"));
  const [csv, setCsv] = useState("");
  const [run2] = useRun(reload);
  const [result, setResult] = useState(null);
  return (
    <div>
      <p>Paste a statement as CSV with the header <code>date,merchant,amount,card_holder_email</code> (dates like 2026-12-31, up to 2,000 lines). Lines already imported are skipped.</p>
      <textarea aria-label="Card statement CSV" rows={5} style={{ width: "100%" }} value={csv} onChange={(e) => setCsv(e.target.value)} />
      <button className="btn" type="button" disabled={busy || !csv.trim()} onClick={async () => { const r = await run(() => api.expImportCard(csv), "Imported."); if (r && r.added !== undefined) { setResult(r); setCsv(""); reload(); } }}>Import</button>
      {result && <p role="status">Added {result.added}, skipped {result.skipped}. {(result.errors || []).join(" ")}</p>}
      {state.data && <Table title="Not matched yet" rows={state.data} cols={[["date", "Date"], ["holder", "Card holder"], ["merchant", "Merchant"], ["amount", "Amount"], ["suggestedClaim", "Suggested claim", (r) => r.suggestedClaim?.number || "—"]]}
        actions={(r) => <>{r.suggestedClaim && <button className="btn" type="button" onClick={() => run2(() => api.expCardAction(r.id, { action: "MATCH", claimId: r.suggestedClaim.id }), "Matched.")}>Match</button>}
          <button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("Why ignore this line?"); if (note) run2(() => api.expCardAction(r.id, { action: "IGNORE", note }), "Ignored."); }}>Ignore</button></>} />}
    </div>
  );
}

/** Which accounts a paid claim is recorded against. Choosing them is what lets "Post to accounting" work; nothing is assumed. */
function AccountsForm({ policy, run, busy }) {
  const cur = policy.accounts || {};
  const [accounts, setAccounts] = useState(null);
  const [failed, setFailed] = useState(false);
  const [catPick, setCatPick] = useState(Object.fromEntries((policy.categories || []).map((c) => [c.code, c.accountId || ""])));
  const [pick, setPick] = useState({ expenseAccountId: cur.expenseAccountId || "", paymentAccountId: cur.paymentAccountId || "", advanceAccountId: cur.advanceAccountId || "" });
  useEffect(() => { let live = true; getAccounts().then((a) => { if (live) setAccounts(a.filter((x) => !x.group)); }).catch(() => { if (live) setFailed(true); }); return () => { live = false; }; }, []);
  if (failed) return <p className="muted">Accounting accounts can't be listed (accounting may be off, or you may not have an accounting role), so claims can't be posted from here.</p>;
  if (!accounts) return null;
  const sel = (k, label) => (
    <label>{label}<select value={pick[k]} onChange={(e) => setPick({ ...pick, [k]: e.target.value })}>
      <option value="">Not chosen</option>
      {accounts.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}
    </select></label>
  );
  return (
    <form aria-label="Accounting accounts" onSubmit={(e) => { e.preventDefault(); run(() => api.expSavePolicy({ accounts: pick }), "Accounts saved."); }}>
      <h3>Accounting accounts</h3>
      <p className="muted">Used when a paid claim is posted: expenses go to the expense account, the money leaves the payment account, and an advance already given comes out of the advances account. Mileage and per diem always use the expense account.</p>
      {sel("expenseAccountId", "Expense account")}{sel("paymentAccountId", "Payment (bank or cash) account")}{sel("advanceAccountId", "Employee advances account")}
      <button className="btn" type="submit" disabled={busy}>Save accounts</button>
      {(policy.categories || []).length > 0 && <div aria-label="Category accounts">
        <h4>Account for each category</h4>
        <p className="muted">A category without its own account uses the expense account above.</p>
        {(policy.categories || []).map((c) => <label key={c.code}>{c.name}<select aria-label={`Account for ${c.name}`} value={catPick[c.code] || ""} onChange={(e) => setCatPick({ ...catPick, [c.code]: e.target.value })}>
          <option value="">Use the expense account</option>
          {accounts.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}
        </select></label>)}
        <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expSavePolicy({ categories: (policy.categories || []).map((c) => ({ ...c, accountId: catPick[c.code] || undefined })) }), "Category accounts saved.")}>Save category accounts</button>
      </div>}
    </form>
  );
}

function PolicyTab({ policy, run, busy }) {
  const [cats, setCats] = useState((policy.categories || []).map((c) => `${c.code},${c.name},${c.limitPerClaimLine ?? ""},${c.noteRequired ? "note" : ""}`).join("\n"));
  const [rates, setRates] = useState((policy.perDiem || []).map((r) => `${r.code},${r.label || ""},${r.perDay}`).join("\n"));
  return (
    <div>
      <Form title="Policy" initial={policy} submit="Save settings" resetOnOk={false} busy={busy} fields={[{ k: "currency", label: "Currency" }, { k: "receiptRequiredOver", label: "Receipt needed over", type: "number" }, { k: "level2Threshold", label: "Second approval from (0 = never)", type: "number" }, { k: "mileageRate", label: "Mileage rate per km (blank = none)", type: "number" }, { k: "maxAgeDays", label: "Claim lines older than (days) are flagged", type: "number" }, { k: "fxTolerancePct", label: "Typed exchange rate may differ from Accounting by (%) before a second approval", type: "number" }]}
        onSubmit={(b) => run(() => api.expSavePolicy(b), "Policy saved.")} />
      <AccountsForm policy={policy} run={run} busy={busy} />
      <h3>Categories</h3><p>One per line: <code>CODE,Name,limit per line (optional),note (if a note is required)</code></p>
      <textarea aria-label="Categories" rows={5} style={{ width: "100%" }} value={cats} onChange={(e) => setCats(e.target.value)} />
      <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expSavePolicy({ categories: cats.split("\n").filter((l) => l.trim()).map((l) => { const [code, name, limit, note] = l.split(",").map((x) => x.trim()); return { code, name, limitPerClaimLine: limit || undefined, noteRequired: note === "note", accountId: (policy.categories || []).find((x) => x.code === code)?.accountId }; }) }), "Categories saved.")}>Save categories</button>
      <h3>Per-diem rates</h3><p>One per line: <code>CODE,Label,amount per day</code>. No rate is assumed.</p>
      <textarea aria-label="Per-diem rates" rows={4} style={{ width: "100%" }} value={rates} onChange={(e) => setRates(e.target.value)} />
      <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.expSavePolicy({ perDiem: rates.split("\n").filter((l) => l.trim()).map((l) => { const [code, label, perDay] = l.split(",").map((x) => x.trim()); return { code, label, perDay }; }) }), "Rates saved.")}>Save rates</button>
    </div>
  );
}

function ReportsTab() {
  const [range, setRange] = useState({ from: "", to: "" });
  const [state] = usePage(() => api.expAnalytics(range.from, range.to), [range.from, range.to]);
  const [bill] = usePage(() => api.expBillable());
  return (
    <div>
      <label>From <input type="date" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} /></label> <label>To <input type="date" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} /></label>
      {state.data && <><Kv data={state.data} labels={{ claimsCounted: "Approved or paid claims", total: "Total", billable: "Billable part", claimsWithFlags: "Claims that had policy flags", averageHoursToApprove: "Average hours to approve" }} />
        <Bars title="By category" data={state.data.byCategory} /><Bars title="By month" data={state.data.byMonth} /><Bars title="By department" data={state.data.byDepartment} /><Bars title="By person" data={state.data.byEmployee} /></>}
      {bill.data && <Table title="Billable lines waiting to be invoiced" rows={bill.data} cols={[["claim", "Claim"], ["date", "Date"], ["merchant", "What"], ["amount", "Amount"], ["billTo", "Bill to"], ["projectId", "Project"]]} />}
    </div>
  );
}
