import { useEffect, useState } from "react";
import { NavLink, Outlet } from "react-router-dom";
import { hrStatus } from "../../api/hr";
import PageHeader from "../../components/PageHeader";
import "../../styles/pages/crm.css";
import "../../styles/pages/accounting.css";

// [path, label, end, administrators only]
const TABS = [["/hr/me", "My HR", false, false], ["/hr/my-team", "My team", false, false], ["/hr", "Directory", true, false], ["/hr/org-chart", "Org chart", false, false], ["/hr/leave", "Leave", false, false], ["/hr/attendance", "Attendance", false, false], ["/hr/benefits", "Benefits", false, false], ["/hr/engagement", "Surveys and rewards", false, false], ["/hr/news", "News and policies", false, false], ["/hr/people", "Teams and recognition", false, false], ["/hr/performance", "Performance", false, false], ["/hr/learning", "Learning", false, false], ["/hr/recruiting", "Recruiting", false, true], ["/hr/interviews", "My interviews", false, false], ["/hr/cases", "Concerns", false, false], ["/hr/workforce", "Workforce", false, true], ["/hr/tasks", "My tasks", false, false], ["/hr/payslips", "My payslips", false, false, "payroll"], ["/hr/claims", "My claims", false, false, "payroll"], ["/hr/declarations", "My declarations", false, false, "payroll"], ["/hr/payroll", "Payroll", false, false, "payrollAdmin"], ["/hr/setup", "Departments and designations", false, true], ["/hr/leave-setup", "Leave setup", false, true], ["/hr/checklist-setup", "Checklist setup", false, true]];

/** Checks the feature switch and the caller's access once, then shows the sub-pages. */
export default function HrLayout() {
  const [state, setState] = useState({ loading: true });
  useEffect(() => {
    let live = true;
    (async () => {
      try {
        const s = await hrStatus();
        if (!s.enabled) return live && setState({ off: true });
        if (s.allowed === false) return live && setState({ denied: s.reason });
        live && setState({ status: s });
      } catch { live && setState({ error: true }); }
    })();
    return () => { live = false; };
  }, []);

  if (state.loading) return <div className="crm-page" role="status">Loading HR…</div>;
  if (state.off) return <div className="crm-page"><div className="empty-state"><h2>HR isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (hr).</p></div></div>;
  if (state.denied) return <div className="crm-page"><div className="empty-state"><h2>No HR access</h2><p>{state.denied}</p></div></div>;
  if (state.error) return <div className="crm-page"><div className="empty-state"><h2>Couldn't open HR</h2><p>Check your connection and reload the page.</p></div></div>;

  const admin = !!state.status.admin;
  return (
    <div className="acc-page">
      <PageHeader title="HR" description="People, departments, reporting lines and employment history." />
      <nav className="crm-tabs" aria-label="HR sections">
        {TABS.filter(([, , , adminOnly, pay]) => (admin || !adminOnly) && (!pay || (pay === "payroll" ? state.status.payroll?.enabled : state.status.payroll?.admin))).map(([to, label, end]) => <NavLink key={to} to={to} end={end} className={({ isActive }) => "crm-tab" + (isActive ? " active" : "")}>{label}</NavLink>)}
      </nav>
      <Outlet context={{ admin, myEmployeeId: state.status.employeeId, payroll: state.status.payroll }} />
    </div>
  );
}
