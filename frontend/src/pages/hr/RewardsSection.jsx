import { useCallback, useEffect, useState } from "react";
import { decideRedemption, getMyRewards, getRewardItems, getRewardRedemptions, getRewardSettings, grantRewardPoints, redeemReward, saveRewardItem, saveRewardSettings, listEmployees } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Reward points: earned from recognition or an HR grant, spent on catalogue items that HR then fulfils. Points have no cash value and payroll never reads them. */
export default function RewardsSection({ admin }) {
  const { show } = useToast();
  const [mine, setMine] = useState(null);
  const [items, setItems] = useState([]);
  const [reds, setReds] = useState([]);
  const [queue, setQueue] = useState([]);
  const [settings, setSettings] = useState(null);
  const [people, setPeople] = useState([]);
  const [error, setError] = useState(false);
  const [nf, setNf] = useState({ name: "", pointsCost: "", stock: "" });
  const [gf, setGf] = useState({ employeeId: "", points: "", reason: "" });

  const load = useCallback(async () => {
    try {
      setError(false);
      setItems(await getRewardItems());
      setReds(await getRewardRedemptions("mine"));
      try { setMine(await getMyRewards()); } catch (e) { if (e?.response?.status === 404) setMine({ balance: null, ledger: [] }); else throw e; }
      if (admin) { setQueue(await getRewardRedemptions("all")); setSettings(await getRewardSettings()); }
    } catch { setError(true); }
  }, [admin]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { if (admin) listEmployees({ size: 200 }).then((r) => setPeople(r?.items || [])).catch(() => {}); }, [admin]);
  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); return null; } }

  if (error) return <p role="alert">Couldn't load rewards. <button className="btn" type="button" onClick={load}>Retry</button></p>;
  if (!mine) return <p role="status">Loading rewards…</p>;

  return (
    <section aria-label="Rewards">
      <h3>Rewards</h3>
      {mine.balance != null && <p>Your points: <strong>{mine.balance}</strong></p>}
      {items.length === 0 ? <p className="muted">No rewards are on offer yet.</p> : (
        <table className="crm-table"><thead><tr><th>Reward</th><th className="acc-num">Points</th><th>Left</th><th /></tr></thead>
          <tbody>{items.map((i) => (
            <tr key={i.id}><td>{i.name}{!i.active && " (hidden)"}{i.description ? <span className="muted"> — {i.description}</span> : null}</td><td className="acc-num">{i.pointsCost}</td><td>{i.stock == null ? "unlimited" : i.stock}</td>
              <td>{i.active && mine.balance != null && <button className="btn" type="button" disabled={mine.balance < i.pointsCost || i.stock === 0} onClick={() => { if (window.confirm(`Spend ${i.pointsCost} points on ${i.name}?`)) run(() => redeemReward(i.id), "Requested. HR will confirm."); }}>Redeem</button>}</td></tr>
          ))}</tbody></table>
      )}
      <h4>My requests</h4>
      {reds.length === 0 ? <p className="muted">None.</p> : <ul>{reds.map((r) => <li key={r.id}>{r.item} ({r.pointsSpent} points): <strong>{r.status}</strong>{r.note ? ` — ${r.note}` : ""}</li>)}</ul>}
      {mine.ledger.length > 0 && <><h4>Points history</h4><ul>{mine.ledger.slice(0, 10).map((e, i) => <li key={i}>{e.points > 0 ? "+" : ""}{e.points} {e.kind.toLowerCase()} {e.reason}</li>)}</ul></>}

      {admin && (
        <>
          <h4>Requests to fulfil</h4>
          {queue.filter((r) => r.status === "PENDING").length === 0 ? <p className="muted">Nothing waiting.</p> : (
            <table className="crm-table"><tbody>{queue.filter((r) => r.status === "PENDING").map((r) => (
              <tr key={r.id}><td>{r.employee}</td><td>{r.item}</td><td className="acc-num">{r.pointsSpent}</td>
                <td><button className="btn" type="button" onClick={() => run(() => decideRedemption(r.id, true), "Marked as given.")}>Fulfil</button>{" "}
                  <button className="btn" type="button" onClick={() => { const n = window.prompt("Why is it being rejected? The points go back."); if (n && n.trim()) run(() => decideRedemption(r.id, false, n.trim()), "Rejected and refunded."); }}>Reject</button></td></tr>
            ))}</tbody></table>
          )}
          <form className="crm-panel acc-form-grid" aria-label="New reward" onSubmit={(e) => { e.preventDefault(); run(() => saveRewardItem(null, { name: nf.name, pointsCost: nf.pointsCost, ...(nf.stock !== "" ? { stock: nf.stock } : {}) }), "Reward added.").then((r) => r && setNf({ name: "", pointsCost: "", stock: "" })); }}>
            <h4>Add a reward</h4>
            <label>Name<input required maxLength={100} value={nf.name} onChange={(e) => setNf({ ...nf, name: e.target.value })} /></label>
            <label>Points<input required inputMode="numeric" value={nf.pointsCost} onChange={(e) => setNf({ ...nf, pointsCost: e.target.value })} /></label>
            <label>Stock (blank for unlimited)<input inputMode="numeric" value={nf.stock} onChange={(e) => setNf({ ...nf, stock: e.target.value })} /></label>
            <button className="btn" type="submit">Add reward</button>
          </form>
          <form className="crm-panel acc-form-grid" aria-label="Give points" onSubmit={(e) => { e.preventDefault(); run(() => grantRewardPoints(gf), "Points given.").then((r) => r && setGf({ employeeId: "", points: "", reason: "" })); }}>
            <h4>Give points</h4>
            <label>To<select required value={gf.employeeId} onChange={(e) => setGf({ ...gf, employeeId: e.target.value })}><option value="">Choose</option>{people.map((p) => <option key={p.id} value={p.id}>{p.firstName} {p.lastName}</option>)}</select></label>
            <label>Points<input required inputMode="numeric" value={gf.points} onChange={(e) => setGf({ ...gf, points: e.target.value })} /></label>
            <label>Reason<input required maxLength={300} value={gf.reason} onChange={(e) => setGf({ ...gf, reason: e.target.value })} /></label>
            <button className="btn" type="submit">Give points</button>
          </form>
          {settings && (
            <form className="crm-panel acc-form-grid" aria-label="Recognition points" onSubmit={(e) => { e.preventDefault(); run(() => saveRewardSettings(settings), "Saved."); }}>
              <h4>Points for recognition</h4>
              <label>Points each time someone is recognised (0 is off)<input inputMode="numeric" value={settings.pointsPerRecognition} onChange={(e) => setSettings({ ...settings, pointsPerRecognition: e.target.value })} /></label>
              <label>Most a person can earn this way in a month<input inputMode="numeric" value={settings.monthlyRecognitionCap} onChange={(e) => setSettings({ ...settings, monthlyRecognitionCap: e.target.value })} /></label>
              <button className="btn" type="submit">Save</button>
            </form>
          )}
        </>
      )}
    </section>
  );
}
