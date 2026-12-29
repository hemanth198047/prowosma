import { useCallback, useEffect, useState } from "react";
import { addFiling, getDeclarationReminders, getFilings, getPaySettings, markFilingFiled, savePaySettings } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const EMPTY = { returnType: "", period: "", dueDate: "", amount: "" };

/** A record of statutory returns and payments: due dates are typed by the administrator, and nothing is filed or paid from here. Also holds the declaration controls (proof required, closed years) and reminders. */
export default function FilingRegister() {
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [form, setForm] = useState(EMPTY);
  const [fileForm, setFileForm] = useState({});
  const [settings, setSettings] = useState(null);
  const [lockText, setLockText] = useState("");
  const [reminders, setReminders] = useState([]);
  const load = useCallback(async () => {
    try { setRows(await getFilings()); } catch { setRows([]); }
    try { setReminders(await getDeclarationReminders()); } catch { setReminders([]); }
    try { const s = await getPaySettings(); setSettings(s); setLockText((s.declarationLockedYears || []).join(", ")); } catch { setSettings(null); }
  }, []);
  useEffect(() => { load(); }, [load]);
  const saveDecl = async (patch) => { try { setSettings(await savePaySettings(patch)); show("Saved.", "success"); load(); } catch (x) { show(errText(x, "Couldn't save."), "error"); } };
  return (
    <section aria-label="Filing register">
      <h4>Filing register</h4>
      <p className="muted">A record of the returns and payments you owe and have made. You type the due date; nothing here works it out, files a return or pays anything.</p>
      <form className="crm-panel acc-form-grid" aria-label="Add filing" onSubmit={async (e) => { e.preventDefault(); try { await addFiling({ ...form, ...(form.amount ? {} : { amount: undefined }) }); setForm(EMPTY); show("Added.", "success"); load(); } catch (x) { show(errText(x, "Couldn't add it."), "error"); } }}>
        {[["returnType", "Return or payment", "text"], ["period", "Period (2026-03 or 2026-27)", "text"], ["dueDate", "Due date", "date"], ["amount", "Amount (optional)", "number"]].map(([k, l, t]) => <label key={k}>{l}<input type={t} step="any" required={k !== "amount"} aria-label={l} value={form[k]} onChange={(e) => setForm({ ...form, [k]: e.target.value })} /></label>)}
        <button className="btn" type="submit">Add</button>
      </form>
      {rows.length > 0 && <table className="crm-table" aria-label="Filings"><thead><tr><th>Return</th><th>Period</th><th>Due</th><th>Amount</th><th>Status</th><th>Challan</th><th>Paid</th><th /></tr></thead><tbody>{rows.map((r) => <tr key={r.id}>
        <td>{r.returnType}</td><td>{r.period}</td><td>{r.dueDate}{r.overdue ? " (overdue)" : ""}</td><td>{r.amount ?? ""}</td><td>{r.status}</td><td>{r.challanNumber || ""}</td><td>{r.paidDate || ""}</td>
        <td>{r.status === "PENDING" && <span><input placeholder="Challan number" aria-label={`Challan number for ${r.returnType} ${r.period}`} value={fileForm[r.id]?.challanNumber || ""} onChange={(e) => setFileForm({ ...fileForm, [r.id]: { ...fileForm[r.id], challanNumber: e.target.value } })} /> <input type="date" aria-label={`Paid date for ${r.returnType} ${r.period}`} value={fileForm[r.id]?.paidDate || ""} onChange={(e) => setFileForm({ ...fileForm, [r.id]: { ...fileForm[r.id], paidDate: e.target.value } })} /> <button className="btn" type="button" onClick={async () => { try { await markFilingFiled(r.id, fileForm[r.id] || {}); show("Recorded as filed.", "success"); load(); } catch (x) { show(errText(x, "Couldn't record it."), "error"); } }}>Record as filed</button></span>}</td>
      </tr>)}</tbody></table>}
      <h4>Tax declarations: controls and reminders</h4>
      {settings && <div className="crm-panel">
        <label><input type="checkbox" checked={!!settings.declarationProofRequired} onChange={(e) => saveDecl({ declarationProofRequired: e.target.checked })} /> A proof is needed before a declaration can be verified</label>
        <label>Closed years (comma separated, such as 2025-26)<input aria-label="Closed declaration years" value={lockText} onChange={(e) => setLockText(e.target.value)} /></label>
        <button className="btn" type="button" onClick={() => saveDecl({ declarationLockedYears: lockText.split(",").map((x) => x.trim()).filter(Boolean) })}>Save closed years</button>
      </div>}
      {reminders.length > 0 && <ul aria-label="Declaration reminders">{reminders.map((r) => <li key={r.declarationId}>{r.message}</li>)}</ul>}
    </section>
  );
}
