import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { completeTask, getMyTasks } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

export default function TasksView() {
  const { show } = useToast();
  const [tasks, setTasks] = useState(null);
  const [error, setError] = useState(false);
  const load = useCallback(async () => { try { setError(false); setTasks(await getMyTasks()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  async function done(t) { try { await completeTask(t.id); show("Done.", "success"); load(); } catch (e) { show(e?.response?.data?.message || "That didn't work.", "error"); } }
  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your tasks.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!tasks) return <div className="crm-page" role="status">Loading…</div>;
  const today = new Date().toISOString().slice(0, 10);
  return (
    <div className="crm-page">
      {tasks.length === 0 ? <div className="empty-state"><p>Nothing is waiting for you.</p></div> : (
        <table className="crm-table"><thead><tr><th>Task</th><th>For</th><th>Due</th><th /></tr></thead>
          <tbody>{tasks.map((t) => (
            <tr key={t.id}><td>{t.title}</td><td><Link to={`/hr/employees/${t.employeeId}`}>{t.employee}</Link></td>
              <td>{t.dueDate}{t.dueDate < today && <strong> (overdue)</strong>}</td><td><button className="btn" type="button" onClick={() => done(t)}>Mark done</button></td></tr>))}
          </tbody></table>
      )}
    </div>
  );
}
