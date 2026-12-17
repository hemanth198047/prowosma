import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { createAccount, getAccounts, seedDefaultChart, updateAccount } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { ROOT_LABEL } from "./accHelpers";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function ChartView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [accounts, setAccounts] = useState([]);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState(false);
  const [showInactive, setShowInactive] = useState(false);
  const [form, setForm] = useState({ code: "", name: "", rootType: "ASSET", parentId: "", group: false });
  const [formError, setFormError] = useState("");

  const load = useCallback(async () => {
    try { setError(false); setAccounts(await getAccounts(showInactive)); setLoaded(true); }
    catch { setError(true); }
  }, [showInactive]);
  useEffect(() => { load(); }, [load]);

  const manage = can("MANAGE_ACCOUNTS");
  const groups = accounts.filter((a) => a.group && a.active);

  async function add(e) {
    e.preventDefault();
    setFormError("");
    try {
      await createAccount({ ...form, parentId: form.parentId || null });
      setForm({ code: "", name: "", rootType: form.rootType, parentId: "", group: false });
      show("Account added.", "success");
      load();
    } catch (err) { setFormError(errText(err, "Couldn't add this account.")); }
  }
  async function seed() {
    try { await seedDefaultChart(); show("Starter chart added.", "success"); load(); }
    catch (err) { show(errText(err, "Couldn't add the starter chart."), "error"); }
  }
  async function toggle(a) {
    try { await updateAccount(a.id, { active: !a.active }); load(); }
    catch (err) { show(errText(err, "Couldn't change this account."), "error"); }
  }

  const depth = (a) => { let n = 0, p = a.parentId; while (p && n < 10) { n++; p = accounts.find((x) => x.id === p)?.parentId; } return n; };

  return (
    <div>
      {error && <p role="alert" className="crm-error">Couldn't load the chart of accounts.</p>}
      {loaded && !accounts.length && manage && (
        <div className="crm-panel"><p>No accounts yet.</p><button className="btn btn-primary" type="button" onClick={seed}>Add a starter chart</button> <span className="crm-muted">About 30 common accounts you can rename or archive.</span></div>
      )}
      <div className="crm-toolbar">
        <label><input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} /> Show archived</label>
      </div>
      <table className="crm-table">
        <thead><tr><th>Code</th><th>Name</th><th>Type</th><th>Kind</th><th /></tr></thead>
        <tbody>
          {accounts.map((a) => (
            <tr key={a.id} style={a.active ? undefined : { opacity: 0.55 }}>
              <td>{a.code}</td>
              <td><span className="acc-indent" style={{ paddingLeft: depth(a) * 16, fontWeight: a.group ? 600 : 400 }}>{a.name}</span></td>
              <td>{ROOT_LABEL[a.rootType] || a.rootType}</td>
              <td>{a.group ? "Group" : "Ledger"}{!a.active && " · archived"}</td>
              <td>{manage && <button className="btn" type="button" onClick={() => toggle(a)}>{a.active ? "Archive" : "Restore"}</button>}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {manage && (
        <form className="crm-panel" onSubmit={add} aria-label="Add account">
          <div className="acc-form-grid">
            <label>Code<input value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value })} required /></label>
            <label>Name<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></label>
            <label>Type
              <select value={form.rootType} onChange={(e) => setForm({ ...form, rootType: e.target.value })}>
                {Object.entries(ROOT_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
              </select>
            </label>
            <label>Parent group
              <select value={form.parentId} onChange={(e) => setForm({ ...form, parentId: e.target.value })}>
                <option value="">None</option>
                {groups.filter((g) => g.rootType === form.rootType).map((g) => <option key={g.id} value={g.id}>{g.code} · {g.name}</option>)}
              </select>
            </label>
            <label><span>Group (holds other accounts, can't be posted to)</span><input type="checkbox" checked={form.group} onChange={(e) => setForm({ ...form, group: e.target.checked })} /></label>
          </div>
          {formError && <p role="alert" className="crm-error">{formError}</p>}
          <button className="btn btn-primary" type="submit" style={{ marginTop: 10 }}>Add account</button>
        </form>
      )}
    </div>
  );
}
