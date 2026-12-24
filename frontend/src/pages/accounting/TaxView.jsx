import CsvButton from "./CsvButton";
import { N } from "./csv";
import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { createTaxCode, getAccounts, getAccSettings, getTaxCodes, getTaxSummary, setTaxCodeActive } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { digits, fmt, today } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export function TaxCodesView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [accounts, setAccounts] = useState([]);
  const [error, setError] = useState(false);
  const blank = { name: "", kind: "SALES", rate: "", accountId: "" };
  const [form, setForm] = useState(blank);
  const [formError, setFormError] = useState("");
  const load = useCallback(async () => { try { setError(false); setRows(await getTaxCodes(true)); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { (async () => { try { setAccounts(await getAccounts()); } catch { /* the form simply has no accounts to offer */ } })(); }, []);
  const eligible = accounts.filter((a) => !a.group && a.active && (a.rootType === "LIABILITY" || (form.kind === "PURCHASE" && a.rootType === "ASSET")));
  const name = (id) => { const a = accounts.find((x) => x.id === id); return a ? `${a.code} · ${a.name}` : ""; };
  async function add(e) {
    e.preventDefault(); setFormError("");
    if (!/^\d{1,3}(\.\d{1,4})?$/.test(form.rate.trim()) || Number(form.rate) > 100) return setFormError("The rate must be between 0 and 100, with at most 4 decimals.");
    try { await createTaxCode({ ...form, rate: form.rate.trim() }); setForm(blank); show("Tax code added.", "success"); load(); }
    catch (err) { setFormError(errText(err, "Couldn't add this tax code.")); }
  }
  async function toggle(t) {
    try { await setTaxCodeActive(t.id, !t.active); load(); } catch (err) { show(errText(err, "Couldn't change this tax code."), "error"); }
  }
  return (
    <div>
      <p className="crm-muted">A rate can't be edited, because posted documents keep the rate they used. To change a rate, archive the code and add a new one.</p>
      {error && <p role="alert" className="crm-error">Couldn't load tax codes.</p>}
      <table className="crm-table">
        <thead><tr><th>Name</th><th>Applies to</th><th className="acc-num">Rate</th><th>Tax account</th><th /></tr></thead>
        <tbody>
          {rows.map((t) => (
            <tr key={t.id} style={t.active ? undefined : { opacity: 0.55 }}>
              <td>{t.name}{!t.active && " · archived"}</td><td>{t.kind === "SALES" ? "Sales" : "Purchases"}</td><td className="acc-num">{t.rate}%</td><td>{name(t.accountId)}</td>
              <td>{can("MANAGE_ACCOUNTS") && <button className="btn" type="button" onClick={() => toggle(t)}>{t.active ? "Archive" : "Restore"}</button>}</td>
            </tr>
          ))}
          {!rows.length && !error && <tr><td colSpan={5} className="crm-muted">No tax codes yet.</td></tr>}
        </tbody>
      </table>
      {can("MANAGE_ACCOUNTS") && (
        <form className="crm-panel" onSubmit={add} aria-label="Add tax code">
          <div className="acc-form-grid">
            <label>Name<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required maxLength={100} /></label>
            <label>Applies to
              <select value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value, accountId: "" })}>
                <option value="SALES">Sales</option><option value="PURCHASE">Purchases</option>
              </select>
            </label>
            <label>Rate (%)<input className="acc-num" inputMode="decimal" value={form.rate} onChange={(e) => setForm({ ...form, rate: e.target.value })} required /></label>
            <label>Tax account
              <select value={form.accountId} onChange={(e) => setForm({ ...form, accountId: e.target.value })} required>
                <option value="">Choose an account</option>
                {eligible.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
              </select>
            </label>
          </div>
          {formError && <p role="alert" className="crm-error">{formError}</p>}
          <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Add tax code</button>
        </form>
      )}
    </div>
  );
}

export function TaxSummaryView() {
  const [from, setFrom] = useState(`${today().slice(0, 8)}01`);
  const [to, setTo] = useState(today());
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  async function run(e) {
    e?.preventDefault(); setError("");
    try { setData(await getTaxSummary({ from, to })); } catch (err) { setData(null); setError(errText(err, "Couldn't run the tax summary.")); }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { run(); }, []);
  const d = digits(data?.currency);
  return (
    <div>
      <form className="crm-toolbar" onSubmit={run} aria-label="Tax summary filters">
        <label>From <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>To <input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        <button className="btn btn-primary" type="submit">Run</button>
      </form>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {data && (
        <>
          <CsvButton filename={`tax-summary-${data.from || ""}-${data.to || ""}.csv`} rows={() => [["Tax code", "Applies to", "Rate %", "Net amount", "Tax"], ...data.rows.map((r) => [r.name, r.kind === "SALES" ? "Sales" : "Purchases", N(r.rate), N(r.base), N(r.tax)]), ["Tax collected on sales", "", "", "", N(data.collected)], ["Tax paid on purchases", "", "", "", N(data.paid)], ["Net tax payable", "", "", "", N(data.payable)]]} />
          <table className="crm-table">
            <caption className="crm-muted">Tax on posted invoices and bills, less credit and debit notes ({data.currency}). Voided documents are left out.</caption>
            <thead><tr><th>Tax code</th><th>Applies to</th><th className="acc-num">Rate</th><th className="acc-num">Net amount</th><th className="acc-num">Tax</th></tr></thead>
            <tbody>
              {data.rows.map((r) => <tr key={r.taxCodeId}><td>{r.name}</td><td>{r.kind === "SALES" ? "Sales" : "Purchases"}</td><td className="acc-num">{r.rate}%</td><td className="acc-num">{fmt(r.base, d)}</td><td className="acc-num">{fmt(r.tax, d)}</td></tr>)}
              {!data.rows.length && <tr><td colSpan={5} className="crm-muted">No taxed documents in this period.</td></tr>}
            </tbody>
            <tfoot>
              <tr><th colSpan={4}>Tax collected on sales</th><th className="acc-num">{fmt(data.collected, d)}</th></tr>
              <tr><th colSpan={4}>Tax paid on purchases</th><th className="acc-num">{fmt(data.paid, d)}</th></tr>
              <tr><th colSpan={4}>Net tax payable</th><th className="acc-num">{fmt(data.payable, d)}</th></tr>
            </tfoot>
          </table>
        </>
      )}
    </div>
  );
}
