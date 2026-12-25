import { useCallback, useEffect, useState } from "react";
import { createAsset, getAssets, getAssetsUnreturned, retireAsset, returnAsset } from "../../api/hr";

const EMPTY = { tag: "", name: "", category: "LAPTOP" };

/** The asset register: HR adds items, sees who holds what, retires items, and sees what leavers still hold. HR administrators only. */
export default function AssetRegisterSection() {
  const [rows, setRows] = useState(null);
  const [leavers, setLeavers] = useState([]);
  const [state, setState] = useState("loading");
  const [form, setForm] = useState(EMPTY);
  const [error, setError] = useState("");
  const load = useCallback(() => {
    Promise.all([getAssets(), getAssetsUnreturned()]).then(([a, u]) => { setRows(a); setLeavers(u); setState("ok"); }).catch((e) => setState(e?.response?.status === 403 ? "hidden" : "error"));
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn) => { setError(""); try { await fn(); load(); } catch (e) { setError(e?.response?.data?.message || "That didn't work."); } };
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load the asset register.</p>;
  if (!rows) return null;
  const add = async (e) => { e.preventDefault(); await act(async () => { await createAsset(form); setForm(EMPTY); }); };
  return (
    <section aria-label="Asset register">
      <h3>Company assets</h3>
      {leavers.length > 0 && <div role="alert" className="acc-error">{leavers.length} item{leavers.length === 1 ? " is" : "s are"} still with people who have left: {leavers.map((a) => `${a.tag} (${a.holderName})`).join(", ")}.</div>}
      <form onSubmit={add} aria-label="Add asset">
        <input required aria-label="Asset tag" placeholder="Tag, e.g. LT-0042" value={form.tag} onChange={(e) => setForm({ ...form, tag: e.target.value })} />
        <input required aria-label="Asset name" placeholder="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
        <select aria-label="Asset category" value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>{["LAPTOP", "PHONE", "ACCESS", "VEHICLE", "OTHER"].map((c) => <option key={c} value={c}>{c.toLowerCase()}</option>)}</select>
        <button className="btn" type="submit">Add asset</button>
      </form>
      {error && <div role="alert" className="acc-error">{error}</div>}
      {rows.length === 0 ? <p className="muted">No assets registered yet.</p> : (
        <table className="crm-table"><thead><tr><th>Tag</th><th>Name</th><th>Status</th><th>Held by</th><th /></tr></thead>
          <tbody>{rows.map((a) => (
            <tr key={a.id}><td>{a.tag}</td><td>{a.name}</td><td>{a.status.toLowerCase()}</td><td>{a.holderName || ""}</td>
              <td>{a.status === "ISSUED" && <button className="btn" type="button" onClick={() => act(() => returnAsset(a.id, undefined, a.holderEmployeeId))}>Take back {a.tag}</button>}
                {a.status === "AVAILABLE" && <button className="btn" type="button" onClick={() => act(() => retireAsset(a.id))}>Retire {a.tag}</button>}</td></tr>))}
          </tbody></table>)}
    </section>
  );
}
