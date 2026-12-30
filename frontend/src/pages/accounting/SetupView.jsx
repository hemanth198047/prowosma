import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { setCashFlowClasses, closeFiscalYear, createFiscalYear, getAccounts, getAccMembers, getAccSettings, getFiscalYears, setAccMember, reopenFiscalYear, setBaseCurrency, setReceivablesAccount, setPayablesAccount, setCashAccounts, setSelfApproval, setFiscalYearStatus, setLockDate } from "../../api/accounting";
import PeriodBalances from "./PeriodBalances";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function SetupView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [apAccount, setApAccount] = useState("");
  const [cashIds, setCashIds] = useState([]);
  const [flowClasses, setFlowClasses] = useState({});
  const [years, setYears] = useState([]);
  const [settings, setSettings] = useState(null);
  const [members, setMembers] = useState([]);
  const [equity, setEquity] = useState([]);
  const [assets, setAssets] = useState([]);
  const [flowCandidates, setFlowCandidates] = useState([]);
  const [liabilities, setLiabilities] = useState([]);
  const [arAccount, setArAccount] = useState("");
  const [closing, setClosing] = useState({ yearId: "", accountId: "" });
  const [error, setError] = useState(false);
  const [fy, setFy] = useState({ name: "", startDate: "", endDate: "" });
  const [lock, setLock] = useState("");
  const [currency, setCurrency] = useState("");
  const [member, setMember] = useState({ email: "", role: "ACCOUNTANT" });
  const manage = can("MANAGE_PERIODS");
  const people = can("MANAGE_MEMBERS");

  const load = useCallback(async () => {
    try {
      setError(false);
      const [y, s] = await Promise.all([getFiscalYears(), getAccSettings()]);
      if (manage) { try { const all = await getAccounts(); setEquity(all.filter((a) => a.rootType === "EQUITY" && !a.group && a.active)); setFlowCandidates(all.filter((a) => !a.group && a.active && ["ASSET", "LIABILITY", "EQUITY"].includes(a.rootType))); setAssets(all.filter((a) => a.rootType === "ASSET" && !a.group && a.active)); setLiabilities(all.filter((a) => a.rootType === "LIABILITY" && !a.group && a.active)); } catch { /* the list is only needed for closing a year */ } }
      setYears(y); setSettings(s); setLock(s.periodLockDate || ""); setArAccount(s.receivablesAccountId || ""); setApAccount(s.payablesAccountId || ""); setCashIds(s.cashAccountIds || []); setFlowClasses(s.cashFlowClasses || {}); setCurrency(s.baseCurrency || "");
      if (people) setMembers(await getAccMembers());
    } catch { setError(true); }
  }, [people, manage]);
  useEffect(() => { load(); }, [load]);

  const run = async (fn, ok) => {
    try { await fn(); show(ok, "success"); load(); }
    catch (err) { show(errText(err, "That didn't work."), "error"); }
  };

  return (
    <div>
      {error && <p role="alert" className="crm-error">Couldn't load the accounting setup.</p>}
      <section className="crm-panel" aria-label="Fiscal years">
        <h3>Fiscal years</h3>
        <p className="crm-muted">Entries can only be dated inside an open fiscal year.</p>
        <table className="crm-table">
          <thead><tr><th>Name</th><th>Start</th><th>End</th><th>Status</th><th /></tr></thead>
          <tbody>
            {years.map((y) => (
              <tr key={y.id}><td>{y.name}</td><td>{y.startDate}</td><td>{y.endDate}</td><td>{y.status}</td>
                <td>{manage && (y.closingEntryId
                  ? <button className="btn" type="button" onClick={() => run(() => reopenFiscalYear(y.id), "Year reopened and the closing entry reversed.")}>Reopen year</button>
                  : <>
                      <button className="btn" type="button" onClick={() => run(() => setFiscalYearStatus(y.id, y.status === "OPEN" ? "CLOSED" : "OPEN"), y.status === "OPEN" ? "Year closed." : "Year reopened.")}>{y.status === "OPEN" ? "Close year" : "Reopen"}</button>
                      {y.status === "OPEN" && <button className="btn" type="button" onClick={() => setClosing({ yearId: y.id, accountId: equity[0]?.id || "" })}>Close with closing entry…</button>}
                    </>)}</td></tr>
            ))}
            {!years.length && <tr><td colSpan={5} className="crm-muted">No fiscal years yet. Add one before posting entries.</td></tr>}
          </tbody>
        </table>
        {manage && closing.yearId && (
          <form className="crm-panel" aria-label="Close year with closing entry" onSubmit={(e) => { e.preventDefault(); run(() => closeFiscalYear(closing.yearId, closing.accountId), "Closing entry posted and year closed."); setClosing({ yearId: "", accountId: "" }); }}>
            <p>Moves this year's income and expenses into one equity account, so the year's profit or loss becomes part of equity, then closes the year. You can undo it with Reopen year.</p>
            <label>Equity account that receives the profit or loss
              <select value={closing.accountId} onChange={(e) => setClosing({ ...closing, accountId: e.target.value })} required>
                <option value="">Choose an account</option>
                {equity.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
              </select>
            </label>
            <div className="crm-toolbar" style={{ marginTop: 8 }}>
              <button className="btn btn-primary" type="submit" disabled={!closing.accountId}>Post closing entry and close year</button>
              <button className="btn" type="button" onClick={() => setClosing({ yearId: "", accountId: "" })}>Cancel</button>
            </div>
          </form>
        )}
        {manage && (
          <form className="acc-form-grid" style={{ marginTop: 10 }} aria-label="Add fiscal year" onSubmit={(e) => { e.preventDefault(); run(() => createFiscalYear(fy), "Fiscal year added."); }}>
            <label>Name<input value={fy.name} onChange={(e) => setFy({ ...fy, name: e.target.value })} required /></label>
            <label>Start<input type="date" value={fy.startDate} onChange={(e) => setFy({ ...fy, startDate: e.target.value })} required /></label>
            <label>End<input type="date" value={fy.endDate} onChange={(e) => setFy({ ...fy, endDate: e.target.value })} required /></label>
            <button className="btn btn-primary" type="submit">Add year</button>
          </form>
        )}
      </section>

      <section className="crm-panel" aria-label="Period lock">
        <h3>Lock date</h3>
        <p className="crm-muted">Nothing can be posted on or before this date, so closed periods stay as reported.</p>
        {manage ? (
          <form className="crm-toolbar" onSubmit={(e) => { e.preventDefault(); run(() => setLockDate(lock), lock ? "Lock date set." : "Lock date cleared."); }}>
            <input type="date" aria-label="Lock date" value={lock} onChange={(e) => setLock(e.target.value)} />
            <button className="btn btn-primary" type="submit">Save</button>
          </form>
        ) : <p>{settings?.periodLockDate || "Not set"}</p>}
      </section>

      <PeriodBalances manage={manage} />

      <section className="crm-panel" aria-label="Currency">
        <h3>Currency</h3>
        <p className="crm-muted">All entries are in the base currency. It can't be changed once an entry has been posted.</p>
        {manage ? (
          <form className="crm-toolbar" onSubmit={(e) => { e.preventDefault(); run(() => setBaseCurrency(currency), "Currency saved."); }}>
            <input aria-label="Base currency" value={currency} maxLength={3} onChange={(e) => setCurrency(e.target.value.toUpperCase())} />
            <button className="btn btn-primary" type="submit">Save</button>
          </form>
        ) : <p>{settings?.baseCurrency}</p>}
      </section>

      <section className="crm-panel" aria-label="Receivables account">
        <h3>Receivables account</h3>
        <p className="crm-muted">The account that invoices debit and receipts credit. Only invoices and receipts move it, so customer balances always match the ledger. It can't change once an invoice is issued.</p>
        {manage ? (
          <form className="crm-toolbar" onSubmit={(e) => { e.preventDefault(); run(() => setReceivablesAccount(arAccount), "Receivables account saved."); }}>
            <select aria-label="Receivables account" value={arAccount} onChange={(e) => setArAccount(e.target.value)} required>
              <option value="">Choose an account</option>
              {assets.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
            </select>
            <button className="btn btn-primary" type="submit" disabled={!arAccount}>Save</button>
          </form>
        ) : <p>{settings?.receivablesAccountId ? "Set" : "Not set"}</p>}
      </section>

      <section className="crm-panel" aria-label="Payables account">
        <h3>Payables account</h3>
        <p className="crm-muted">The account that bills credit and payments debit. Only bills and payments move it, so vendor balances always match the ledger. It can't change once a bill is posted.</p>
        {manage ? (
          <form className="crm-toolbar" onSubmit={(e) => { e.preventDefault(); run(() => setPayablesAccount(apAccount), "Payables account saved."); }}>
            <select aria-label="Payables account" value={apAccount} onChange={(e) => setApAccount(e.target.value)} required>
              <option value="">Choose an account</option>
              {liabilities.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
            </select>
            <button className="btn btn-primary" type="submit" disabled={!apAccount}>Save</button>
          </form>
        ) : <p>{settings?.payablesAccountId ? "Set" : "Not set"}</p>}
      </section>

      <section className="crm-panel" aria-label="Cash accounts">
        <h3>Cash accounts</h3>
        <p className="crm-muted">The bank and cash accounts that count as cash in the cash flow statement.</p>
        {manage ? (
          <form onSubmit={(e) => { e.preventDefault(); run(() => setCashAccounts(cashIds), "Cash accounts saved."); }}>
            {assets.filter((a) => a.id !== settings?.receivablesAccountId).map((a) => (
              <label key={a.id} style={{ display: "block" }}>
                <input type="checkbox" checked={cashIds.includes(a.id)} onChange={(e) => setCashIds((ids) => (e.target.checked ? [...ids, a.id] : ids.filter((x) => x !== a.id)))} /> {a.code} · {a.name}
              </label>
            ))}
            <button className="btn btn-primary" type="submit" style={{ marginTop: 8 }}>Save cash accounts</button>
          </form>
        ) : <p>{(settings?.cashAccountIds || []).length ? `${settings.cashAccountIds.length} chosen` : "Not set"}</p>}
      </section>

      <section className="crm-panel" aria-label="Cash flow sections">
        <h3>Cash flow sections</h3>
        <p className="crm-muted">Each account is placed in operating, investing or financing by its type. Choose a section here to override that for one account. Cash accounts are not listed.</p>
        {manage ? (
          <form onSubmit={(e) => { e.preventDefault(); run(() => setCashFlowClasses(flowClasses), "Cash flow sections saved."); }}>
            {flowCandidates.filter((a) => !cashIds.includes(a.id)).map((a) => (
              <label key={a.id} style={{ display: "block" }}>{a.code} &mdash; {a.name}{" "}
                <select aria-label={`Section for ${a.code}`} value={flowClasses[a.id] || "DEFAULT"} onChange={(e) => setFlowClasses((m) => ({ ...m, [a.id]: e.target.value }))}>
                  <option value="DEFAULT">By account type</option><option value="OPERATING">Operating</option><option value="INVESTING">Investing</option><option value="FINANCING">Financing</option>
                </select>
              </label>
            ))}
            <button className="btn btn-primary" type="submit" style={{ marginTop: 8 }}>Save cash flow sections</button>
          </form>
        ) : <p>{Object.keys(settings?.cashFlowClasses || {}).length} overrides</p>}
      </section>

      <section className="crm-panel" aria-label="Draft approval">
        <h3>Draft approval</h3>
        <p className="crm-muted">Drafts are prepared by one person and approved by another. Turn this on only if you work alone or are happy for the preparer to approve their own drafts.</p>
        {manage ? (
          <label><input type="checkbox" checked={!!settings?.selfApproval} onChange={(e) => run(() => setSelfApproval(e.target.checked), e.target.checked ? "People can approve their own drafts." : "Someone else must approve each draft.")} /> Let people approve drafts they submitted</label>
        ) : <p>{settings?.selfApproval ? "People can approve their own drafts." : "Someone else must approve each draft."}</p>}
      </section>

      {people && (
        <section className="crm-panel" aria-label="Access">
          <h3>Who can use accounting</h3>
          <p className="crm-muted">Workspace owners and admins always have full access. Everyone else needs a role here.</p>
          <table className="crm-table">
            <thead><tr><th>Person</th><th>Role</th></tr></thead>
            <tbody>{members.map((m) => <tr key={m.email}><td>{m.email}</td><td>{m.role}</td></tr>)}{!members.length && <tr><td colSpan={2} className="crm-muted">No one has been given a role yet.</td></tr>}</tbody>
          </table>
          <form className="crm-toolbar" style={{ marginTop: 10 }} aria-label="Give access" onSubmit={(e) => { e.preventDefault(); run(() => setAccMember(member.email, member.role), "Role saved."); }}>
            <input type="email" aria-label="Email" placeholder="name@company.com" value={member.email} onChange={(e) => setMember({ ...member, email: e.target.value })} required />
            <select aria-label="Role" value={member.role} onChange={(e) => setMember({ ...member, role: e.target.value })}>
              <option value="ACC_ADMIN">Accounting admin</option><option value="ACCOUNTANT">Accountant</option><option value="VIEWER">Viewer</option>
            </select>
            <button className="btn btn-primary" type="submit">Save role</button>
          </form>
        </section>
      )}
    </div>
  );
}
