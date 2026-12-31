import { useEffect, useState } from "react";
import { NavLink, Outlet } from "react-router-dom";
import { crmMe, crmStatus } from "../../api/crm";
import PageHeader from "../../components/PageHeader";
import "../../styles/pages/crm.css";

// [path, label, end, CRM object the person must be able to read]
const TABS = [["/crm", "Home", true], ["/crm/leads", "Leads", false, "LEAD"], ["/crm/deals", "Deals", false, "DEAL"], ["/crm/companies", "Companies", false, "COMPANY"], ["/crm/contacts", "Contacts", false, "CONTACT"],
  ["/crm/quotes", "Quotes", false, "QUOTE"], ["/crm/contracts", "Contracts", false, "CONTRACT"], ["/crm/products", "Products", false, "PRODUCT"], ["/crm/price-books", "Price books", false, "PRODUCT"], ["/crm/partners", "Partners", false, "PARTNER"],
  ["/crm/campaigns", "Campaigns", false, "CAMPAIGN"], ["/crm/tickets", "Tickets", false, "TICKET"], ["/crm/articles", "Knowledge base", false, "KNOWLEDGE"],
  ["/crm/success", "Customer success", false, "HEALTH"], ["/crm/reports", "Reports", false, "DEAL|LEAD|TICKET|CONTRACT"], ["/crm/targets", "Targets", false, "FORECAST"], ["/crm/data", "Data", false, "COMPANY|CONTACT|LEAD|DEAL", "IMPORT|EXPORT"], ["/crm/automations", "Automations", false], ["/crm/support-hours", "Support hours", false, "SETTINGS", "CONFIGURE"], ["/crm/support", "Support hub", false, "TICKET"], ["/crm/desk", "Service desk", false, "TICKET"], ["/crm/contract-docs", "Contract documents", false, "CONTRACT"], ["/crm/marketing", "Marketing tools", false, "CAMPAIGN"], ["/crm/territories", "Territories", false, "SETTINGS", "CONFIGURE"], ["/crm/integrations", "Integrations", false, "SETTINGS", "CONFIGURE"]];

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
        {TABS.filter(([, , , obj, action]) => !obj || obj.split("|").some((o) => (action || "READ").split("|").some((a) => can(o, a)))).map(([to, label, end]) => <NavLink key={to} to={to} end={end} className={({ isActive }) => "crm-tab" + (isActive ? " active" : "")}>{label}</NavLink>)}
      </nav>
      <Outlet context={{ me: state.me, can }} />
    </div>
  );
}
