import { useEffect, useState } from "react";
import { NavLink, Outlet } from "react-router-dom";
import { accMe, accStatus } from "../../api/accounting";
import PageHeader from "../../components/PageHeader";
import "../../styles/pages/crm.css";
import "../../styles/pages/accounting.css";

// [path, label, end, action the person needs]
const TABS = [["/accounting", "Journal", true, "READ"], ["/accounting/scheduled-reversals", "Scheduled reversals", false, "READ"], ["/accounting/foreign-currency", "Foreign currency", false, "READ"], ["/accounting/drafts", "Drafts", false, "READ"], ["/accounting/accounts", "Chart of accounts", false, "READ"], ["/accounting/customers", "Customers", false, "READ"], ["/accounting/invoices", "Invoices", false, "READ"], ["/accounting/ageing", "Receivables ageing", false, "READ"], ["/accounting/vendors", "Vendors", false, "READ"], ["/accounting/bills", "Bills", false, "READ"], ["/accounting/payables-ageing", "Payables ageing", false, "READ"], ["/accounting/tax-codes", "Tax codes", false, "READ"], ["/accounting/tax-summary", "Tax summary", false, "READ"], ["/accounting/reconcile", "Bank reconciliation", false, "READ"], ["/accounting/ledger", "General ledger", false, "READ"],
  ["/accounting/trial-balance", "Trial balance", false, "READ"],
  ["/accounting/profit-and-loss", "Profit and loss", false, "READ"], ["/accounting/cash-flow", "Cash flow", false, "READ"], ["/accounting/budget", "Budget", false, "READ"], ["/accounting/balance-sheet", "Balance sheet", false, "READ"], ["/accounting/setup", "Setup", false, "READ"]];

/** Checks the feature switch and the caller's accounting role once, then shows the sub-pages. */
export default function AccountingLayout() {
  const [state, setState] = useState({ loading: true });
  useEffect(() => {
    let live = true;
    (async () => {
      try {
        const s = await accStatus();
        if (!s.enabled) return live && setState({ off: true });
        if (s.allowed === false) return live && setState({ denied: s.reason });
        const me = await accMe();
        live && setState({ me });
      } catch {
        live && setState({ error: true });
      }
    })();
    return () => { live = false; };
  }, []);

  if (state.loading) return <div className="crm-page" role="status">Loading accounting…</div>;
  if (state.off) return <div className="crm-page"><div className="empty-state"><h2>Accounting isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (accounting).</p></div></div>;
  if (state.denied) return <div className="crm-page"><div className="empty-state"><h2>No accounting access</h2><p>{state.denied}</p></div></div>;
  if (state.error) return <div className="crm-page"><div className="empty-state"><h2>Couldn't open accounting</h2><p>Check your connection and reload the page.</p></div></div>;

  const can = (action) => !!state.me?.can?.includes(action);
  return (
    <div className="acc-page">
      <PageHeader title="Accounting" description="Chart of accounts, journal entries, ledger and trial balance." />
      <nav className="crm-tabs" aria-label="Accounting sections">
        {TABS.filter(([, , , a]) => can(a)).map(([to, label, end]) => <NavLink key={to} to={to} end={end} className={({ isActive }) => "crm-tab" + (isActive ? " active" : "")}>{label}</NavLink>)}
      </nav>
      <Outlet context={{ me: state.me, can }} />
    </div>
  );
}
