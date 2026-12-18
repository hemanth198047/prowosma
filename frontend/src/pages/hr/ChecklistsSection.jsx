import { useCallback, useEffect, useState } from "react";
import { cancelChecklist, completeTask, getChecklistTemplates, getEmployeeChecklists, reopenTask, startChecklist } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const WHO = { HR: "HR", MANAGER: "Manager", EMPLOYEE: "Employee" };

/** The onboarding and offboarding checklists of one person, shown on their profile. Only appears when there is something to show or HR can start one. */
export default function ChecklistsSection({ employeeId, admin }) {
  const { show } = useToast();
  const [lists, setLists] = useState(null);
  const [templates, setTemplates] = useState([]);
  const [pick, setPick] = useState("");
  const load = useCallback(async () => {
    try { setLists(await getEmployeeChecklists(employeeId)); } catch { setLists(null); }
    if (admin) { try { setTemplates((await getChecklistTemplates()).filter((t) => t.active)); } catch { setTemplates([]); } }
  }, [employeeId, admin]);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (e) { show(errText(e, "That didn't work."), "error"); } };
  if (lists === null || (lists.length === 0 && !admin)) return null;
  return (
    <section aria-label="Checklists">
      <h3>Checklists</h3>
      {admin && (
        <div className="crm-toolbar">
          <select aria-label="Checklist template" value={pick} onChange={(e) => setPick(e.target.value)}>
            <option value="">Start a checklist…</option>{templates.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
          </select>
          <button className="btn" type="button" disabled={!pick} onClick={() => act(() => startChecklist(employeeId, { templateId: pick }).then(() => setPick("")), "Checklist started.")}>Start</button>
        </div>
      )}
      {lists.map((cl) => (
        <div key={cl.id} className="crm-panel">
          <strong>{cl.name}</strong> <span className="muted">{cl.status === "CANCELLED" ? "Cancelled" : `${cl.done} of ${cl.total} done`}</span>
          {admin && cl.status !== "CANCELLED" && <button className="btn" type="button" onClick={() => act(() => cancelChecklist(cl.id), "Checklist cancelled.")}>Cancel checklist</button>}
          <ul>
            {cl.tasks.map((t) => (
              <li key={t.id}>
                <label>
                  <input type="checkbox" checked={t.done} disabled={cl.status === "CANCELLED" || (t.done ? !admin : !t.canComplete)}
                    onChange={() => act(() => (t.done ? reopenTask(t.id) : completeTask(t.id)), t.done ? "Reopened." : "Done.")} />
                  {" "}{t.title}
                </label>
                <span className="muted"> {WHO[t.assignee]} · due {t.dueDate}{t.done && t.doneBy ? ` · done by ${t.doneBy}` : ""}</span>
              </li>
            ))}
          </ul>
        </div>
      ))}
    </section>
  );
}
