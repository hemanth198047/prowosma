import { useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import SubsPayments from "../components/SubsPayments";
import InvoiceToAccounting from "../components/InvoiceToAccounting";
import { useToast } from "../components/ToastContext";

const rows = (s) => (s || "").split("\n").map((x) => x.trim()).filter(Boolean);

/** Subscriptions you sell to your customers. This is separate from Prowosma's own plan and billing. No payment provider is connected. */
export default function SubscriptionsPage() {
  const [tab, setTab] = useState("subs");
  const [toAcc, setToAcc] = useState(null);
  const { show } = useToast();
  const [state, reload] = usePage(async () => ({ me: await api.sbMe(), plans: await api.sbPlans(), subs: await api.sbSubs(), invoices: await api.sbInvoices(), coupons: await api.sbCoupons() }));
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Subscriptions" flag="subscriptions" onRetry={reload}>{({ me, plans, subs, invoices, coupons }) => (
      <div className="acc-page">
        <PageHeader title="Customer subscriptions" description="Recurring plans you sell to your customers. This is separate from your own Prowosma plan. Payments are recorded by a person unless you switch on the TEST gateway (no real gateway is connected), reminders and retries are listed for you to act on (nothing is emailed), and nothing is posted to accounting." />
        {!me.manager && <p role="note">You can look but not change.</p>}
        <Tabs tabs={[["subs", "Subscriptions"], ["invoices", "Invoices"], ["dunning", "Dunning"], ["payments", "Payments"], ["plans", "Plans"], ["coupons", "Coupons"], ["reports", "Reports"]]} value={tab} onChange={setTab} />
        {tab === "plans" && <>
          {me.manager && <Form title="New plan" fields={[{ k: "code", label: "Code", req: true }, { k: "name", label: "Name", req: true }, { k: "model", label: "Pricing", type: "select", req: true, options: [["FLAT", "Flat price"], ["PER_USER", "Per user"], ["TIERED", "Graduated tiers"], ["VOLUME", "Volume tiers"], ["METERED", "Metered usage"]] }, { k: "interval", label: "Every", type: "select", options: [["MONTH", "Month"], ["YEAR", "Year"]] }, { k: "currency", label: "Currency", req: true }, { k: "price", label: "Price (flat, per user, or base fee)", type: "number" }, { k: "trialDays", label: "Free trial days", type: "number" }, { k: "tiers", label: "Tiers, one per line: up to, price per unit (leave 'up to' empty for the last)", type: "textarea" }, { k: "meterUnit", label: "Metered: unit name" }, { k: "includedUnits", label: "Metered: units included", type: "number" }, { k: "unitPrice", label: "Metered: price per extra unit", type: "number" }, { k: "addons", label: "Add-ons, one per line: code, name, price", type: "textarea" }]} submit="Create plan" busy={busy}
            onSubmit={(b) => run(() => api.sbSavePlan(null, { ...b, tiers: rows(b.tiers).map((l) => { const [upTo, unitPrice] = l.split(",").map((x) => x.trim()); return { upTo, unitPrice }; }), addons: rows(b.addons).map((l) => { const [code, name, price] = l.split(",").map((x) => x.trim()); return { code, name, price }; }) }), "Plan created.")} />}
          <Table rows={plans} cols={[["code", "Code"], ["name", "Name"], ["model", "Pricing"], ["interval", "Every"], ["price", "Price"], ["trialDays", "Trial days"], ["active", "Open", (p) => (p.active ? "Yes" : "No")]]} actions={(p) => me.manager && <button className="btn btn-secondary" type="button" onClick={() => run(() => api.sbSavePlan(p.id, { ...p, active: !p.active }), "Updated.")}>{p.active ? "Close to new" : "Reopen"}</button>} />
        </>}
        {tab === "coupons" && <>
          {me.manager && <Form title="New coupon" fields={[{ k: "code", label: "Code", req: true }, { k: "type", label: "Type", type: "select", req: true, options: [["PERCENT", "Percent off"], ["FIXED", "Amount off"]] }, { k: "value", label: "Value", type: "number", req: true }, { k: "cycles", label: "For how many invoices (empty = always)", type: "number" }, { k: "maxRedemptions", label: "Most uses", type: "number" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.sbAddCoupon(b), "Added.")} />}
          <Table rows={coupons} cols={[["code", "Code"], ["type", "Type"], ["value", "Value"], ["cycles", "Invoices"], ["redeemed", "Used"], ["maxRedemptions", "Limit"]]} />
        </>}
        {tab === "subs" && <>
          {me.manager && <Form title="New subscription" fields={[{ k: "customerName", label: "Customer", req: true }, { k: "customerEmail", label: "Email", type: "email", req: true }, { k: "planId", label: "Plan", type: "select", req: true, options: plans.filter((p) => p.active).map((p) => [p.id, p.name]) }, { k: "quantity", label: "Users or quantity", type: "number" }, { k: "startsOn", label: "Starts", type: "date" }, { k: "coupon", label: "Coupon code" }, { k: "addons", label: "Add-ons, one per line: code, quantity", type: "textarea" }]} submit="Start" busy={busy}
            onSubmit={(b) => run(() => api.sbCreate({ ...b, addons: rows(b.addons).map((l) => { const [code, quantity] = l.split(",").map((x) => x.trim()); return { code, quantity }; }) }), "Subscription started.")} />}
          {me.manager && <p><button className="btn" type="button" disabled={busy} onClick={async () => { const r = await run(() => api.sbRunBilling(), "Billing run done."); if (r) window.alert(`Renewed ${r.renewed}, trials ended ${r.trialsEnded}, cancelled ${r.cancelled}.`); }}>Run renewals and billing now</button> Running it again changes nothing that is already billed.</p>}
          <Table rows={subs} cols={[["number", "Number"], ["customerName", "Customer"], ["status", "Status"], ["quantity", "Qty"], ["periodPrice", "Per period"], ["currentPeriodEnd", "Renews / ends"], ["cancelAtPeriodEnd", "Ends then", (s) => (s.cancelAtPeriodEnd ? "Yes" : "")]]}
            actions={(s) => me.manager && <>
              {s.status === "ACTIVE" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const quantity = window.prompt("New quantity (blank = same)", s.quantity); const planId = window.prompt("New plan id (blank = same)"); run(() => api.sbAct(s.id, "change", { quantity: quantity || undefined, planId: planId || undefined }), "Changed. The unused part of the period was credited or charged."); }}>Change</button>}
              {s.status === "ACTIVE" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const planId = window.prompt("Plan id to switch to (a different billing interval or currency)"); if (!planId) return; const exchangeRate = window.prompt("Exchange rate (only if the currency changes, else blank)"); run(() => api.sbSwitch(s.id, { planId, ...(exchangeRate ? { exchangeRate } : {}) }), "Switched. The unused part of the paid period was credited."); }}>Switch interval / currency</button>}
              {s.status === "ACTIVE" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sbAct(s.id, "pause"), "Paused.")}>Pause</button>}
              {s.status === "PAUSED" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.sbAct(s.id, "resume"), "Resumed and billed.")}>Resume</button>}
              {s.status === "ACTIVE" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const key = window.prompt("Usage record key (a repeat of the same key counts once)"), quantity = key && window.prompt("Quantity used"); if (quantity) run(() => api.sbAct(s.id, "usage", { key, quantity }), "Recorded."); }}>Usage</button>}
              {!["CANCELLED"].includes(s.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reason = window.prompt("Why is it being cancelled?"); if (reason) run(() => api.sbAct(s.id, "cancel", { reason, atPeriodEnd: window.confirm("OK = cancel at the end of the paid period. Cancel = cancel now.") }), "Done."); }}>Cancel</button>}</>} />
        </>}
        {tab === "invoices" && <Table rows={invoices} cols={[["number", "Invoice"], ["customerName", "Customer"], ["kind", "Kind"], ["periodStart", "From"], ["periodEnd", "To"], ["total", "Total"], ["paid", "Paid"], ["status", "Status"]]}
          actions={(i) => me.manager && i.status === "OPEN" && <>
            <button className="btn" type="button" disabled={busy} onClick={() => { const owed = Number(i.total) - Number(i.paid); const amount = window.prompt(`Amount received (owed ${owed})`, owed), reference = amount && window.prompt("Payment reference"); if (reference) run(() => api.sbInvoiceAct(i.id, "pay", { amount, reference }), "Payment recorded."); }}>Record payment</button>
            <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sbCharge(i.id), "Charge attempted.")}>Charge by gateway</button>
            <button className="btn btn-secondary" type="button" onClick={() => setToAcc(i)}>Send to accounting</button>
            <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sbInvoiceAct(i.id, "failed-attempt", { reason: window.prompt("What happened?") || "" }), "Failed attempt recorded.")}>Payment failed</button>
            <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reason = window.prompt("Why void it?"); if (reason) run(() => api.sbInvoiceAct(i.id, "void", { reason }), "Voided."); }}>Void</button></>} />}
        {tab === "invoices" && toAcc && <InvoiceToAccounting invoice={toAcc} onClose={() => setToAcc(null)} onDone={(m) => { show(m, "success"); setToAcc(null); reload(); }} />}
        {tab === "payments" && <SubsPayments manager={me.manager} subs={subs} />}
        {tab === "dunning" && <Dunning manager={me.manager} />}
        {tab === "reports" && <Reports />}
      </div>
    )}</Gate>
  );
}

function Dunning({ manager }) {
  const [s, reload] = usePage(() => api.sbDunning(false));
  const [run, busy] = useRun(reload);
  return (
    <div>
      <p>Overdue invoices and what to do about each. Nothing is sent from here: contact the customer yourself, record the retry result on the invoice, and apply to cancel the ones past their last retry.</p>
      {manager && <Form title="Retry schedule" fields={[{ k: "days", label: "Days after the due date, comma separated", initial: "3,5,7" }]} submit="Save" busy={busy} onSubmit={(b) => run(() => api.sbDunningConfig((b.days || "").split(",").map((x) => x.trim()).filter(Boolean)), "Saved.")} />}
      <Table rows={(s.data || []).map((r) => ({ ...r, id: r.invoiceId }))} cols={[["number", "Invoice"], ["customer", "Customer"], ["daysLate", "Days late"], ["attempts", "Tries"], ["action", "To do"]]} empty="Nothing needs doing." />
      {manager && <button className="btn" type="button" disabled={busy} onClick={() => window.confirm("Cancel subscriptions that are past their last retry?") && run(() => api.sbDunning(true), "Applied.")}>Apply cancellations</button>}
    </div>
  );
}

function Reports() {
  const [s] = usePage(async () => ({ r: await api.sbReport(), v: await api.sbRevenue() }));
  if (!s.data) return <p>Loading…</p>;
  const { r, v } = s.data;
  return (
    <div>
      <Kv data={{ ...r, ...r.last30Days }} labels={{ mrr: "Monthly recurring revenue", arr: "Annual recurring revenue", activeSubscriptions: "Active", trials: "In trial", paused: "Paused", pastDue: "Past due", cancelled: "Cancelled", newMrr: "New (30 days)", expansionMrr: "Expansion (30 days)", contractionMrr: "Contraction (30 days)", churnedMrr: "Churned (30 days)", revenueChurnPercent: "Revenue churn %", netRevenueRetentionPercent: "Net revenue retention %", averageRevenuePerCustomer: "Average per customer", lifetimeValue: "Customer lifetime value" }} />
      <p>{r.note}</p>
      <Kv data={v} labels={{ asOf: "As of", recognised: "Revenue recognised (straight line, by day)", deferred: "Deferred" }} />
      <p>{v.note}</p>
      <Table title="Paid periods still running" rows={(v.open || []).map((x) => ({ ...x, id: x.invoice }))} cols={[["invoice", "Invoice"], ["customer", "Customer"], ["recognised", "Recognised"], ["deferred", "Deferred"], ["endsOn", "Ends"]]} />
      <Bars title="MRR movement, last 30 days" data={r.last30Days} />
    </div>
  );
}
