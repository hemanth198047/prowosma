import { svgToPng } from "../utils/svgToPng";
import { treeLayout } from "../utils/boardLayout";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Table, usePage, useRun } from "../components/OpsKit";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import * as api from "../api/ops";

const COLORS = ["#fef08a", "#fbcfe8", "#bbf7d0", "#bfdbfe", "#fed7aa", "#e0e7ff", "#ffffff"];
const centre = (e) => ({ x: e.x + (e.w || 0) / 2, y: e.y + (e.h || 0) / 2 });

/** List of boards, and the board itself. Changes by other people appear within a few seconds (polling, not live cursors). */
export default function BoardPage() {
  const [openId, setOpenId] = useState(null);
  const [state, reload] = usePage(async () => ({ boards: await api.brdList(), templates: await api.brdTemplates() }));
  const [run, busy] = useRun(reload);
  if (openId) return <Canvas id={openId} onBack={() => { setOpenId(null); reload(); }} />;
  return (
    <Gate state={state} name="Whiteboards" flag="board" onRetry={reload}>{({ boards, templates }) => (
      <div className="acc-page">
        <PageHeader title="Whiteboards" description="An open canvas for notes, shapes, connectors and drawings. Others see your changes within a few seconds; there are no live cursors." />
        <Form title="New board" fields={[{ k: "title", label: "Title", req: true }, { k: "template", label: "Start from", type: "select", options: templates.map((t) => [t.id, t.name]) }, { k: "projectId", label: "Project id (optional)" }]} submit="Create board" busy={busy} onSubmit={async (b) => { const r = await run(() => api.brdCreate(b), "Board created."); if (r && r.id) setOpenId(r.id); return !!r; }} />
        <Table rows={boards} cols={[["title", "Board"], ["owner", "Owner"], ["updatedAt", "Last change"], ["canEdit", "You can edit"]]} actions={(b) => <button className="btn" type="button" onClick={() => setOpenId(b.id)}>Open</button>} />
      </div>
    )}</Gate>
  );
}

function Canvas({ id, onBack }) {
  const { show } = useToast();
  const [board, setBoard] = useState(null);
  const [els, setEls] = useState({});
  const [rev, setRev] = useState(0);
  const [tool, setTool] = useState("select");
  const [sel, setSel] = useState(null);
  const [view, setView] = useState({ x: 0, y: 0, k: 1 });
  const [color, setColor] = useState(COLORS[0]);
  const [pen, setPen] = useState(null);
  const [drag, setDrag] = useState(null);
  const [from, setFrom] = useState(null);
  const [panel, setPanel] = useState(false);
  const [present, setPresent] = useState(null);
  const [comments, setComments] = useState([]);
  const [versions, setVersions] = useState([]);
  const [now, setNow] = useState(Date.now());
  const svg = useRef(null);
  const revRef = useRef(0);
  const fail = useCallback((e) => show(apiErrorMessage(e), "error"), [show]);

  const merge = useCallback((list) => setEls((cur) => { const n = { ...cur }; for (const e of list) { if (e.deleted) delete n[e.id]; else n[e.id] = e; } return n; }), []);
  useEffect(() => { api.brdOpen(id).then((b) => { setBoard(b); merge(b.elements); revRef.current = b.rev; setRev(b.rev); }).catch(fail); }, [id, merge, fail]);
  useEffect(() => {
    const t = setInterval(async () => {
      try { const c = await api.brdChanges(id, revRef.current); merge(c.elements); if (c.rev > revRef.current) { revRef.current = c.rev; setRev(c.rev); } setBoard((b) => b && { ...b, voting: c.voting, timerEndsAt: c.timerEndsAt, title: c.title }); } catch { /* next tick */ }
      setNow(Date.now());
    }, 3000);
    return () => clearInterval(t);
  }, [id, merge]);
  useEffect(() => { if (panel && sel) api.brdComments(id).then(setComments).catch(() => {}); }, [panel, sel, id, rev]);

  const world = (ev) => { const r = svg.current.getBoundingClientRect(); return { x: (ev.clientX - r.left - view.x) / view.k, y: (ev.clientY - r.top - view.y) / view.k }; };
  const list = useMemo(() => Object.values(els).sort((a, b) => (a.layer || 0) - (b.layer || 0)), [els]);
  const canEdit = board?.canEdit;
  const save = async (fn) => { try { const r = await fn(); return r; } catch (e) { if (e?.response?.status === 409 && e.response.data?.current) merge([e.response.data.current]); fail(e); return null; } };

  const addAt = async (p) => {
    const base = { x: p.x, y: p.y };
    const body = tool === "STICKY" ? { type: "STICKY", ...base, w: 180, h: 120, color, text: "New note" }
      : tool === "TEXT" ? { type: "TEXT", ...base, w: 200, h: 40, text: "Text", color: "#ffffff" }
      : tool === "FRAME" ? { type: "FRAME", ...base, w: 500, h: 350, text: "Frame", color: "#f1f5f9" }
      : { type: "SHAPE", shape: tool, ...base, w: 160, h: 80, color, text: "" };
    const e = await save(() => api.brdAdd(id, body)); if (e) { merge([e]); setSel(e.id); setTool("select"); }
  };

  const onDown = (ev) => {
    if (!canEdit && tool !== "select") return;
    const p = world(ev);
    if (tool === "PEN") { setPen([[p.x, p.y]]); ev.currentTarget.setPointerCapture?.(ev.pointerId); return; }
    if (["STICKY", "TEXT", "FRAME", "RECT", "ELLIPSE", "DIAMOND"].includes(tool)) { addAt(p); return; }
    if (tool === "select" && ev.target === svg.current) { setSel(null); setDrag({ pan: true, sx: ev.clientX, sy: ev.clientY, vx: view.x, vy: view.y }); }
  };
  const onMove = (ev) => {
    if (pen) setPen((a) => [...a, [world(ev).x, world(ev).y]]);
    else if (drag?.pan) setView({ ...view, x: drag.vx + ev.clientX - drag.sx, y: drag.vy + ev.clientY - drag.sy });
    else if (drag?.id) { const p = world(ev); setEls((c) => ({ ...c, [drag.id]: { ...c[drag.id], x: p.x - drag.dx, y: p.y - drag.dy } })); setDrag({ ...drag, moved: true }); }
  };
  const onUp = async () => {
    if (pen) { const pts = pen.filter((_, i) => i % 2 === 0 || i === pen.length - 1).slice(0, 800); setPen(null); if (pts.length >= 2) { const e = await save(() => api.brdAdd(id, { type: "FREEHAND", points: pts.map(([x, y]) => [Math.round(x), Math.round(y)]), color: "#1e293b" })); if (e) merge([e]); } return; }
    if (drag?.id && drag.moved) { const e = els[drag.id]; const r = await save(() => api.brdChange(id, e.id, { baseRev: drag.baseRev, x: e.x, y: e.y })); if (r) merge([r]); }
    setDrag(null);
  };
  const onElDown = (ev, e) => {
    ev.stopPropagation();
    if (tool === "CONNECTOR" && canEdit) {
      if (!from) setFrom(e.id);
      else if (from !== e.id) { save(() => api.brdAdd(id, { type: "CONNECTOR", from, to: e.id, color: "#475569" })).then((r) => r && merge([r])); setFrom(null); setTool("select"); }
      return;
    }
    setSel(e.id);
    if (tool === "select" && canEdit && !e.locked && e.type !== "CONNECTOR") { const p = world(ev); setDrag({ id: e.id, dx: p.x - e.x, dy: p.y - e.y, baseRev: e.rev }); }
  };
  const onWheel = (ev) => { const k = Math.min(3, Math.max(0.2, view.k * (ev.deltaY < 0 ? 1.1 : 0.9))); setView({ ...view, k }); };
  const selected = sel ? els[sel] : null;
  const frames = list.filter((e) => e.type === "FRAME").sort((a, b) => a.x - b.x || a.y - b.y);
  const goFrame = useCallback((i) => { const f = frames[i]; if (!f) return; const r = svg.current.getBoundingClientRect(); const k = Math.min(r.width / (f.w + 80), r.height / (f.h + 80)); setView({ k, x: r.width / 2 - (f.x + f.w / 2) * k, y: r.height / 2 - (f.y + f.h / 2) * k }); setPresent(i); }, [frames]);
  useEffect(() => {
    if (present === null) return undefined;
    const key = (e) => { if (e.key === "ArrowRight") goFrame(Math.min(frames.length - 1, present + 1)); else if (e.key === "ArrowLeft") goFrame(Math.max(0, present - 1)); else if (e.key === "Escape") setPresent(null); };
    window.addEventListener("keydown", key); return () => window.removeEventListener("keydown", key);
  }, [present, frames, goFrame]);

  const editText = async (e) => { if (!canEdit || e.locked || e.type === "CONNECTOR" || e.type === "FREEHAND") return; const text = window.prompt("Text", e.text || ""); if (text === null) return; const r = await save(() => api.brdChange(id, e.id, { baseRev: e.rev, text })); if (r) merge([r]); };
  const patch = async (e, body) => { const r = await save(() => api.brdChange(id, e.id, { baseRev: e.rev, ...body })); if (r) merge([r]); };
  const remove = async (e) => { const r = await save(() => api.brdRemove(id, e.id)); if (r) { setEls((c) => { const n = { ...c }; delete n[e.id]; return n; }); setSel(null); } };
  const exportSvg = () => { const s = svg.current.cloneNode(true); s.setAttribute("xmlns", "http://www.w3.org/2000/svg"); const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([s.outerHTML], { type: "image/svg+xml" })); a.download = `${board.title}.svg`; a.click(); };
  const exportPng = async () => { try { const blob = await svgToPng(svg.current); const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = `${board.title}.png`; a.click(); } catch (e) { show(e?.message || "The picture could not be made.", "error"); } };
  const tidy = async () => {
    if (!selected || selected.type === "CONNECTOR") { show("Select the box to start from, then tidy.", "error"); return; }
    const moves = treeLayout(els, selected.id);
    if (!moves.length) { show("Nothing connected to this box needs moving.", "info"); return; }
    for (const m of moves) { const cur = els[m.id]; const r = await save(() => api.brdChange(id, m.id, { baseRev: cur.rev, x: m.x, y: m.y })); if (r) merge([r]); }
    show(`Arranged ${moves.length} boxes as a tree.`, "success");
  };
  const exportJson = async () => { const d = await api.brdExport(id); const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([JSON.stringify(d, null, 2)], { type: "application/json" })); a.download = `${board.title}.json`; a.click(); };
  const left = board?.timerEndsAt ? Math.max(0, Math.round((new Date(board.timerEndsAt).getTime() - now) / 1000)) : null;
  const v = board?.voting;

  if (!board) return <div className="crm-page" role="status">Opening board…</div>;
  return (
    <div className="crm-page">
      {present === null && <PageHeader title={board.title} description={canEdit ? "Click a tool, then the canvas. Double-click an item to edit its text. Drag to move." : "You can look at this board but not change it."} />}
      <div style={{ display: "flex", gap: 6, flexWrap: "wrap", margin: "8px 0" }} role="toolbar" aria-label="Board tools">
        <button className="btn btn-secondary" type="button" onClick={onBack}>All boards</button>
        {canEdit && [["select", "Select"], ["STICKY", "Note"], ["RECT", "Box"], ["ELLIPSE", "Oval"], ["DIAMOND", "Diamond"], ["TEXT", "Text"], ["FRAME", "Frame"], ["CONNECTOR", "Connector"], ["PEN", "Pen"]].map(([t, l]) => <button key={t} type="button" aria-pressed={tool === t} className={tool === t ? "btn" : "btn btn-secondary"} onClick={() => { setTool(t); setFrom(null); }}>{l}</button>)}
        {canEdit && COLORS.map((c) => <button key={c} type="button" aria-label={`Colour ${c}`} aria-pressed={color === c} onClick={() => { setColor(c); if (selected && selected.type !== "CONNECTOR") patch(selected, { color: c }); }} style={{ width: 24, height: 24, background: c, border: color === c ? "2px solid #000" : "1px solid #94a3b8", borderRadius: 4 }} />)}
        <button className="btn btn-secondary" type="button" onClick={() => setPanel(!panel)}>{panel ? "Hide panel" : "More"}</button>
        {frames.length > 0 && <button className="btn btn-secondary" type="button" onClick={() => goFrame(0)}>Present</button>}
        {left !== null && <strong role="timer" aria-live="off">{Math.floor(left / 60)}:{String(left % 60).padStart(2, "0")}</strong>}
      </div>
      {from && <p role="status">Now click the item to connect to.</p>}
      <div style={{ display: "flex", gap: 12 }}>
        <svg ref={svg} role="application" aria-label="Whiteboard canvas" width="100%" height={present !== null ? "85vh" : 560} style={{ background: "#f8fafc", border: "1px solid #cbd5e1", borderRadius: 6, touchAction: "none", flex: 1, cursor: tool === "select" ? "default" : "crosshair" }}
          onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onWheel={onWheel}>
          <defs><marker id="arr" markerWidth="10" markerHeight="8" refX="9" refY="4" orient="auto"><path d="M0,0 L10,4 L0,8 z" fill="#475569" /></marker></defs>
          <g transform={`translate(${view.x} ${view.y}) scale(${view.k})`}>
            {list.map((e) => <Item key={e.id} e={e} els={els} selected={sel === e.id} votes={v && !v.open ? v.totals?.[e.id] : v?.mine?.[e.id]} onDown={(ev) => onElDown(ev, e)} onDouble={() => editText(e)} />)}
            {pen && <polyline points={pen.map((p) => p.join(",")).join(" ")} fill="none" stroke="#1e293b" strokeWidth="3" />}
          </g>
        </svg>
        {panel && present === null && (
          <aside style={{ width: 300 }} aria-label="Board panel">
            {selected && <div className="crm-panel"><strong>{selected.type.toLowerCase()}</strong>
              <div style={{ display: "flex", gap: 4, flexWrap: "wrap" }}>
                {canEdit && <button className="btn btn-secondary" type="button" onClick={() => patch(selected, { locked: !selected.locked })}>{selected.locked ? "Unlock" : "Lock"}</button>}
                {canEdit && <button className="btn btn-secondary" type="button" onClick={() => patch(selected, { layer: Math.max(0, ...list.map((x) => x.layer || 0)) + 1 })}>Bring to front</button>}
                {canEdit && <button className="btn btn-secondary" type="button" onClick={() => remove(selected)}>Delete</button>}
                {["STICKY", "TEXT", "SHAPE"].includes(selected.type) && <button className="btn btn-secondary" type="button" onClick={async () => { const r = await save(() => api.brdToTask(id, selected.id)); if (r) show("Task created.", "success"); }}>Make a task</button>}
                {v?.open && ["STICKY", "TEXT", "SHAPE"].includes(selected.type) && <button className="btn" type="button" onClick={async () => { const r = await save(() => api.brdVote(id, selected.id)); if (r) setBoard((b) => ({ ...b, voting: r })); }}>Add a dot</button>}
              </div>
              {selected.taskId && <p>Already a task.</p>}
              <h4>Comments</h4>
              {comments.filter((c) => c.elementId === selected.id).map((c) => <p key={c.id} style={{ opacity: c.resolved ? 0.5 : 1 }}><strong>{c.by}</strong>: {c.text} {!c.resolved && canEdit && <button className="btn btn-secondary" type="button" onClick={async () => { await save(() => api.brdResolve(c.id)); setComments(await api.brdComments(id)); }}>Resolve</button>}</p>)}
              <button className="btn btn-secondary" type="button" onClick={async () => { const text = window.prompt("Comment"); if (text) { await save(() => api.brdComment(id, selected.id, text)); setComments(await api.brdComments(id)); } }}>Add comment</button>
            </div>}
            {canEdit && <div className="crm-panel">
              <h4>Voting</h4>
              {v?.open ? <><p>{v.used} of {v.dots} dots used.</p><button className="btn" type="button" onClick={async () => { const r = await save(() => api.brdVoting(id, { action: "STOP" })); if (r) setBoard((b) => ({ ...b, voting: r })); }}>Stop and show totals</button></>
                : <button className="btn" type="button" onClick={async () => { const dots = window.prompt("Dots each?", "5"); if (dots) { const r = await save(() => api.brdVoting(id, { action: "START", dots })); if (r) setBoard((b) => ({ ...b, voting: r })); } }}>Start voting</button>}
              <h4>Timer</h4>
              <button className="btn btn-secondary" type="button" onClick={() => { const m = window.prompt("Minutes (1 to 120), blank to stop", "5"); save(() => api.brdTimer(id, m || "")); }}>Set timer</button>
            </div>}
            <div className="crm-panel">
              <h4>Versions</h4>
              {canEdit && <button className="btn btn-secondary" type="button" onClick={async () => { const label = window.prompt("Name this version"); if (label !== null) { await save(() => api.brdSaveVersion(id, label)); setVersions(await api.brdVersions(id)); } }}>Save a version</button>}
              <button className="btn btn-secondary" type="button" onClick={async () => setVersions(await api.brdVersions(id))}>Show versions</button>
              {versions.map((s) => <p key={s.id}>{s.label} ({s.count} items) {canEdit && <button className="btn btn-secondary" type="button" onClick={async () => { if (window.confirm("Restore this version? The present board is saved first.")) { const b = await save(() => api.brdRestore(id, s.id)); if (b) { setEls({}); merge(b.elements); revRef.current = b.rev; setRev(b.rev); } } }}>Restore</button>}</p>)}
              <h4>Export</h4>
              <button className="btn btn-secondary" type="button" onClick={exportSvg}>Picture (SVG)</button> <button className="btn btn-secondary" type="button" onClick={exportPng}>Picture (PNG)</button>{canEdit && <> <button className="btn btn-secondary" type="button" onClick={tidy}>Tidy as tree from selected</button></>} <button className="btn btn-secondary" type="button" onClick={exportJson}>Data (JSON)</button>
            </div>
          </aside>
        )}
      </div>
    </div>
  );
}

function Item({ e, els, selected, votes, onDown, onDouble }) {
  const ring = selected ? { stroke: "#4f46e5", strokeWidth: 3 } : { stroke: "#94a3b8", strokeWidth: 1 };
  const label = (x, y, w, h, text) => <foreignObject x={x} y={y} width={w} height={h} style={{ pointerEvents: "none" }}><div style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center", textAlign: "center", fontSize: 14, overflow: "hidden", wordBreak: "break-word", padding: 6, boxSizing: "border-box", color: "#0f172a" }}>{text}</div></foreignObject>;
  const badge = votes ? <g><circle cx={e.x + (e.w || 0)} cy={e.y} r="13" fill="#4f46e5" /><text x={e.x + (e.w || 0)} y={e.y + 5} textAnchor="middle" fill="#fff" fontSize="13">{votes}</text></g> : null;
  if (e.type === "CONNECTOR") {
    const a = els[e.from], b = els[e.to]; if (!a || !b) return null;
    const p = centre(a), q = centre(b);
    return <g onPointerDown={onDown} style={{ cursor: "pointer" }}><line x1={p.x} y1={p.y} x2={q.x} y2={q.y} stroke={selected ? "#4f46e5" : e.color || "#475569"} strokeWidth="6" strokeOpacity="0.01" /><line x1={p.x} y1={p.y} x2={q.x} y2={q.y} stroke={selected ? "#4f46e5" : e.color || "#475569"} strokeWidth="2" markerEnd="url(#arr)" />{e.text && <text x={(p.x + q.x) / 2} y={(p.y + q.y) / 2 - 6} textAnchor="middle" fontSize="12">{e.text}</text>}</g>;
  }
  if (e.type === "FREEHAND") return <polyline onPointerDown={onDown} points={(e.points || []).map((q) => q.join(",")).join(" ")} fill="none" stroke={selected ? "#4f46e5" : e.color || "#1e293b"} strokeWidth="3" style={{ cursor: "pointer" }} />;
  const common = { onPointerDown: onDown, onDoubleClick: onDouble, style: { cursor: e.locked ? "not-allowed" : "move" } };
  if (e.type === "FRAME") return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill={e.color || "#f1f5f9"} fillOpacity="0.5" {...ring} rx="6" /><text x={e.x + 8} y={e.y - 6} fontSize="14" fontWeight="600">{e.text}</text></g>;
  if (e.type === "IMAGE") return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill="#e2e8f0" {...ring} />{label(e.x, e.y, e.w, e.h, "Image from the file library")}</g>;
  if (e.type === "SHAPE") {
    const s = e.shape === "ELLIPSE" ? <ellipse cx={e.x + e.w / 2} cy={e.y + e.h / 2} rx={e.w / 2} ry={e.h / 2} fill={e.color} {...ring} /> : e.shape === "DIAMOND" ? <polygon points={`${e.x + e.w / 2},${e.y} ${e.x + e.w},${e.y + e.h / 2} ${e.x + e.w / 2},${e.y + e.h} ${e.x},${e.y + e.h / 2}`} fill={e.color} {...ring} /> : <rect x={e.x} y={e.y} width={e.w} height={e.h} rx="6" fill={e.color} {...ring} />;
    return <g {...common}>{s}{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
  }
  if (e.type === "TEXT") return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill="transparent" stroke={selected ? "#4f46e5" : "none"} />{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
  return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill={e.color} {...ring} />{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
}
