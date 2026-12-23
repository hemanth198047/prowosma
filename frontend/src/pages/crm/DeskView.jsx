import { useCallback, useEffect, useState } from "react";
import { createCanned, deleteCanned, deskAnalytics, getDeskConfig, listCanned, saveDeskConfig } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

/** Service desk settings and numbers: assignment groups, routing, escalation, the public form, canned replies, and support analytics. */
export default function DeskView() {
  const { show } = useToast();
  const [cfg, setCfg] = useState(null);
  const [groupsText, setGroupsText] = useState("");
  const [routesText, setRoutesText] = useState("");
  const [canned, setCanned] = useState([]);
  const [nc, setNc] = useState({ name: "", body: "" });
  const [stats, setStats] = useState(null);
  const [days, setDays] = useState(30);
  const [denied, setDenied] = useState("");

  const load = useCallback(async () => {
    try {
      const c = await getDeskConfig(); setCfg(c);
      setGroupsText(c.groups.map((g) => `${g.name}: ${g.members.join(", ")}`).join("\n"));
      setRoutesText(Object.entries(c.routes).map(([cat, gid]) => `${cat} = ${c.groups.find((g) => g.id === gid)?.name || ""}`).join("\n"));
    } catch (e) { setDenied(apiErrorMessage(e, "Couldn't load the service desk settings.")); }
    try { setCanned(await listCanned()); } catch { /* shown empty */ }
  }, []);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { deskAnalytics(days).then(setStats).catch(() => setStats(null)); }, [days]);

  if (denied) return <div className="crm-page"><div role="alert" className="empty-state"><p>{denied}</p></div></div>;
  if (!cfg) return <div className="crm-page" role="status">Loading…</div>;

  const save = async (extra = {}) => {
    const prior = new Map(cfg.groups.map((g) => [g.name.toLowerCase(), g.id]));
    const groups = groupsText.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => {
      const [name, rest = ""] = l.split(":"); const n = name.trim();
      return { id: prior.get(n.toLowerCase()), name: n, members: rest.split(",").map((x) => x.trim()).filter(Boolean) };
    });
    try {
      // groups are saved first so routes can point at groups that were just created
      let c = await saveDeskConfig({ groups });
      const byName = new Map(c.groups.map((g) => [g.name.toLowerCase(), g.id]));
      const routes = {};
      for (const l of routesText.split("\n").map((x) => x.trim()).filter(Boolean)) {
        const [cat, gname = ""] = l.split("="); const gid = byName.get(gname.trim().toLowerCase());
        if (!gid) throw Object.assign(new Error(), { response: { data: { message: `Route '${cat.trim()}' names a group that doesn't exist.` } } });
        routes[cat.trim()] = gid;
      }
      c = await saveDeskConfig({ routes, defaultGroupId: cfg.defaultGroupId || "", escalationEnabled: cfg.escalationEnabled, escalateToEmail: cfg.escalateToEmail || "", escalateAfterMinutes: cfg.escalateAfterMinutes, webDefaultAssignee: cfg.webDefaultAssignee || "", ...extra });
      setCfg(c); show("Saved.", "success"); load();
    } catch (e) { show(apiErrorMessage(e, "Couldn't save."), "error"); }
  };
  const webUrl = cfg.webFormEnabled && cfg.webFormKey ? `${window.location.origin}/support/${cfg.webFormKey}` : "";
  return (
    <div className="crm-page" style={{ display: "grid", gap: 18 }}>
      <section className="crm-panel" aria-label="Analytics">
        <h2>Support analytics</h2>
        <label>Last <select value={days} onChange={(e) => setDays(Number(e.target.value))}>{[7, 30, 90, 365].map((d) => <option key={d}>{d}</option>)}</select> days</label>
        {stats ? (
          <>
            <p>{stats.tickets} tickets · {stats.breached} missed a target · {stats.escalated} escalated · customer rating {stats.avgCsat ?? "no answers yet"}{stats.csatResponses ? ` (${stats.csatResponses})` : ""} · NPS {stats.nps ?? "no answers yet"}</p>
            {stats.partial && <p className="crm-muted">There were more tickets than can be counted at once, so these figures are partial.</p>}
            <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Agent</th><th>Resolved</th><th>Avg first reply (min)</th><th>Avg rating</th><th>Missed</th></tr></thead>
              <tbody>{stats.agents.map((a) => <tr key={a.agent}><td>{a.agent}</td><td>{a.resolved}</td><td>{a.avgFirstResponseMinutes ?? "—"}</td><td>{a.avgCsat ?? "—"}</td><td>{a.breached}</td></tr>)}</tbody></table>
          </>
        ) : <p className="crm-muted">No figures available.</p>}
      </section>
      <section className="crm-panel acc-form-grid" aria-label="Groups and routing">
        <h2>Groups, routing and escalation</h2>
        <label>Assignment groups, one per line as <code>Name: agent@example.com, other@example.com</code>
          <textarea rows={4} value={groupsText} onChange={(e) => setGroupsText(e.target.value)} /></label>
        <label>Routing by ticket category, one per line as <code>billing = Finance</code>. New tickets go to the next person in that group, taking turns.
          <textarea rows={3} value={routesText} onChange={(e) => setRoutesText(e.target.value)} /></label>
        <label>Group for tickets with no matching category
          <select value={cfg.defaultGroupId || ""} onChange={(e) => setCfg({ ...cfg, defaultGroupId: e.target.value })}><option value="">None</option>{cfg.groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}</select></label>
        <label><input type="checkbox" checked={cfg.escalationEnabled} onChange={(e) => setCfg({ ...cfg, escalationEnabled: e.target.checked })} /> Escalate tickets that pass their target (flag first, then reassign)</label>
        <label>Reassign to <input type="email" value={cfg.escalateToEmail || ""} onChange={(e) => setCfg({ ...cfg, escalateToEmail: e.target.value })} /></label>
        <label>…if still open after (minutes) <input type="number" min="5" value={cfg.escalateAfterMinutes} onChange={(e) => setCfg({ ...cfg, escalateAfterMinutes: e.target.value })} /></label>
        <label>Assign web-form tickets to <input type="email" value={cfg.webDefaultAssignee || ""} onChange={(e) => setCfg({ ...cfg, webDefaultAssignee: e.target.value })} /></label>
        <div>
          <button type="button" className="btn" onClick={() => save()}>Save</button>{" "}
          {!cfg.webFormEnabled ? <button type="button" className="btn-secondary" onClick={() => save({ webFormEnabled: true })}>Turn on the public support form</button>
            : <><button type="button" className="btn-secondary" onClick={() => save({ webFormEnabled: false })}>Turn off the form</button>{" "}<button type="button" className="btn-secondary" onClick={() => save({ rotateWebFormKey: true })}>Change the form link</button></>}
        </div>
        {webUrl && <p>Public form link: <code>{webUrl}</code></p>}
      </section>
      <section className="crm-panel" aria-label="Canned replies">
        <h2>Canned replies</h2>
        <p className="crm-muted">Use {"{{ticket.number}}"}, {"{{ticket.subject}}"} and {"{{agent}}"} in the text.</p>
        <ul>{canned.map((c) => <li key={c.id}><strong>{c.name}</strong> <button type="button" className="btn-secondary" onClick={async () => { try { await deleteCanned(c.id); load(); } catch (e) { show(apiErrorMessage(e, "Couldn't delete."), "error"); } }}>Delete</button><div className="crm-muted">{c.body}</div></li>)}</ul>
        <form onSubmit={async (e) => { e.preventDefault(); try { await createCanned(nc); setNc({ name: "", body: "" }); load(); } catch (x) { show(apiErrorMessage(x, "Couldn't save."), "error"); } }} style={{ display: "grid", gap: 8 }}>
          <input aria-label="Name" placeholder="Name" value={nc.name} onChange={(e) => setNc({ ...nc, name: e.target.value })} />
          <textarea aria-label="Reply text" rows={3} placeholder="Reply text" value={nc.body} onChange={(e) => setNc({ ...nc, body: e.target.value })} />
          <button className="btn" disabled={!nc.name.trim() || !nc.body.trim()}>Add</button>
        </form>
      </section>
    </div>
  );
}
