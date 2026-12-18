import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { getHrOrgChart } from "../../api/hr";

/** Builds the tree from the flat list. A node whose manager isn't in the list is shown as a root, and a visited set stops any bad data from looping. */
export function buildTree(nodes) {
  const byId = new Map(nodes.map((n) => [n.id, n]));
  const kids = new Map();
  const roots = [];
  for (const n of nodes) {
    if (n.managerId && byId.has(n.managerId) && n.managerId !== n.id) kids.set(n.managerId, [...(kids.get(n.managerId) || []), n]);
    else roots.push(n);
  }
  return { roots, kids };
}

function Branch({ node, kids, seen }) {
  if (seen.has(node.id)) return null;
  const next = new Set(seen).add(node.id);
  const children = kids.get(node.id) || [];
  return (
    <li>
      <Link to={`/hr/employees/${node.id}`}><strong>{node.name}</strong></Link>
      <span className="muted"> {[node.title, node.department].filter(Boolean).join(" · ")}</span>
      {children.length > 0 && <ul>{children.map((c) => <Branch key={c.id} node={c} kids={kids} seen={next} />)}</ul>}
    </li>
  );
}

export default function OrgChartView() {
  const [data, setData] = useState(null);
  const [error, setError] = useState(false);
  useEffect(() => { (async () => { try { setData(await getHrOrgChart()); } catch { setError(true); } })(); }, []);
  const tree = useMemo(() => (data ? buildTree(data.nodes) : null), [data]);
  if (error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load the org chart.</p></div></div>;
  if (!tree) return <div className="crm-page" role="status">Loading…</div>;
  if (data.nodes.length === 0) return <div className="crm-page"><div className="empty-state"><p>No employees yet.</p></div></div>;
  return (
    <div className="crm-page">
      {data.truncated && <p role="status">Showing the first {data.nodes.length} people only.</p>}
      <ul className="acc-tree" aria-label="Org chart">{tree.roots.map((r) => <Branch key={r.id} node={r} kids={tree.kids} seen={new Set()} />)}</ul>
    </div>
  );
}
