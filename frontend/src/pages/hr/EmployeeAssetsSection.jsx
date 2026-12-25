import { useCallback, useEffect, useState } from "react";
import { getAssets, getAssetsHeld, issueAsset, returnAsset } from "../../api/hr";

/** Company items held by one person. HR can hand over items that are in stock and take them back; the person sees what they hold. A leaver's unreturned items are flagged. */
export default function EmployeeAssetsSection({ employeeId, admin, left = false }) {
  const [held, setHeld] = useState(null);
  const [stock, setStock] = useState([]);
  const [pick, setPick] = useState("");
  const [error, setError] = useState("");
  const load = useCallback(() => {
    getAssetsHeld(employeeId).then(setHeld).catch(() => setHeld([]));
    if (admin && !left) getAssets("AVAILABLE").then(setStock).catch(() => setStock([]));
  }, [employeeId, admin, left]);
  useEffect(() => { load(); }, [load]);
  const act = async (fn) => { setError(""); try { await fn(); setPick(""); load(); } catch (e) { setError(e?.response?.data?.message || "That didn't work."); } };
  if (!held || (held.length === 0 && !admin)) return null;
  return (
    <section aria-label="Company assets">
      <h3>Company assets</h3>
      {left && held.length > 0 && <div role="alert" className="acc-error">This person has left and still holds {held.length} item{held.length === 1 ? "" : "s"}. Collect and mark them returned.</div>}
      {held.length === 0 ? <p className="muted">Nothing is issued to this person.</p> : (
        <ul>{held.map((a) => (
          <li key={a.id}>{a.tag} · {a.name} (since {a.issuedOn}){admin && <> <button className="btn" type="button" onClick={() => act(() => returnAsset(a.id))}>Mark returned {a.tag}</button></>}</li>))}
        </ul>)}
      {admin && !left && (
        <div>
          <select aria-label="Asset to issue" value={pick} onChange={(e) => setPick(e.target.value)}>
            <option value="">Choose an item in stock</option>
            {stock.map((a) => <option key={a.id} value={a.id}>{a.tag} · {a.name}</option>)}
          </select>
          <button className="btn" type="button" disabled={!pick} onClick={() => act(() => issueAsset(pick, employeeId))}>Issue</button>
        </div>)}
      {error && <div role="alert" className="acc-error">{error}</div>}
    </section>
  );
}
