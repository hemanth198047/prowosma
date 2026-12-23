import { useEffect, useState } from "react";
import { pfNotices } from "../api/ops";

/** Shows maintenance and service notices posted by the platform owners. Hidden when there are none or the call fails. */
export default function NoticeBanner() {
  const [items, setItems] = useState([]);
  const [closed, setClosed] = useState(() => { try { return JSON.parse(sessionStorage.getItem("prowosma_notices_closed") || "[]"); } catch { return []; } });
  useEffect(() => { if (!localStorage.getItem("token") && !localStorage.getItem("authToken")) { /* token key varies; still try, the call is harmless when signed out */ } let live = true; pfNotices().then((r) => live && setItems(Array.isArray(r) ? r : [])).catch(() => {}); return () => { live = false; }; }, []);
  const open = items.filter((n) => !closed.includes(n.id));
  if (!open.length) return null;
  return <div role="status" style={{ padding: "6px 12px", background: "var(--warn-bg, #fff4d6)", color: "var(--warn-fg, #5c4400)", fontSize: 13 }}>{open.map((n) => <div key={n.id}><strong>{n.title}.</strong> {n.message} <button type="button" className="btn btn-secondary" onClick={() => { const c = [...closed, n.id]; setClosed(c); try { sessionStorage.setItem("prowosma_notices_closed", JSON.stringify(c)); } catch { /* ignore */ } }}>Dismiss</button></div>)}</div>;
}
