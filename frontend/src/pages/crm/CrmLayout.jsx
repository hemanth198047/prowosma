import { useEffect, useState } from "react";
import { NavLink, Outlet } from "react-router-dom";
import { crmMe, crmStatus } from "../../api/crm";
import PageHeader from "../../components/PageHeader";
import "../../styles/pages/crm.css";

const TABS = [["/crm", "Home", true], ["/crm/leads", "Leads"], ["/crm/deals", "Deals"], ["/crm/companies", "Companies"], ["/crm/contacts", "Contacts"]];

export const CrmContext = { me: null };

/** Checks the feature switch and the caller's CRM access once, then shows the sub-pages. Says plainly when the CRM is off or not available to the person. */
export default function CrmLayout() {
  const [state, setState] = useState({ loading: true });
  useEffect(() => {
    let live = true;
    (async () => {
      try {
        const s = await crmStatus();
        if (!s.enabled) return live && setState({ off: true });
        if (s.allowed === false) return live && setState({ denied: s.reason });
        const me = await crmMe();
        live && setState({ me });
      } catch {
        live && setState({ error: true });
      }
    })();
    return () => { live = false; };
  }, []);

  if (state.loading) return <div className="crm-page" role="status">Loading CRM…</div>;
  if (state.off) return <div className="crm-page"><div className="empty-state"><h2>The CRM isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (crm).</p></div></div>;
  if (state.denied) return <div className="crm-page"><div className="empty-state"><h2>No CRM access</h2><p>{state.denied}</p></div></div>;
  if (state.error) return <div className="crm-page"><div className="empty-state"><h2>Couldn't open the CRM</h2><p>Check your connection and reload the page.</p></div></div>;

  const can = (obj, action) => !!state.me?.can?.[obj]?.includes(action);
  return (
    <div className="crm-page">
      <PageHeader title="CRM" description="Leads, deals, companies and contacts in one place." />
      <nav className="crm-tabs" aria-label="CRM sections">
        {TABS.map(([to, label, end]) => <NavLink key={to} to={to} end={end} className={({ isActive }) => "crm-tab" + (isActive ? " active" : "")}>{label}</NavLink>)}
      </nav>
      <Outlet context={{ me: state.me, can }} />
    </div>
  );
}
