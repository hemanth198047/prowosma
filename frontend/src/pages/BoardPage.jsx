import { svgToPng } from "../utils/svgToPng";
import { treeLayout } from "../utils/boardLayout";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Table, usePage, useRun } from "../components/OpsKit";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import * as api from "../api/ops";
import { useAuth } from "../hooks/useAuth";
import { useBoardLive } from "../hooks/useBoardLive";
import { flushQueue, isOffline, loadQueue, newOpId, saveQueue, withQid } from "../utils/boardOffline";

const COLORS = ["#fef08a", "#fbcfe8", "#bbf7d0", "#bfdbfe", "#fed7aa", "#e0e7ff", "#ffffff"];
const centre = (e) => ({ x: e.x + (e.w || 0) / 2, y: e.y + (e.h || 0) / 2 });

const colourOf = (who) => { let h = 0; for (const ch of String(who)) h = (h * 31 + ch.charCodeAt(0)) % 360; return `hsl(${h} 70% 40%)`; };
const IMAGE_TYPES = ["image/png", "image/jpeg", "image/gif", "image/webp"];
const pictures = new Map(); // file id -> promise of a data: URL, so each picture is fetched once per page load
// Pictures are fetched through the board (so everyone who can open the board sees them), never through the uploader's private file library.
const pictureOf = (boardId, elementId, fileId) => {
  const k = `${boardId}/${elementId}/${fileId}`;
  if (!pictures.has(k)) pictures.set(k, api.brdImageBlob(boardId, elementId).then((blob) => new Promise((resolve, reject) => { const r = new FileReader(); r.onload = () => resolve(r.result); r.onerror = reject; r.readAsDataURL(blob); })).catch((e) => { pictures.delete(k); throw e; }));
  return pictures.get(k);
};

/** List of boards, and the board itself. With live boards switched on, changes, cursors and who is here arrive at once; otherwise (or if the connection drops) the page checks every few seconds. */
export default function BoardPage() {
  const [openId, setOpenId] = useState(null);
  const [state, reload] = usePage(async () => ({ boards: await api.brdList(), templates: await api.brdTemplates() }));
  const [run, busy] = useRun(reload);
  const [live, setLive] = useState(null);
  useEffect(() => { let off = false; Promise.resolve(api.brdLive?.()).then((l) => { if (!off && l && typeof l.enabled === "boolean") setLive(l); }).catch(() => {}); return () => { off = true; }; }, []);
  if (openId) return <Canvas id={openId} onBack={() => { setOpenId(null); reload(); }} />;
  return (
    <Gate state={state} name="Whiteboards" flag="board" onRetry={reload}>{({ boards, templates }) => (
      <div className="acc-page">
        <PageHeader title="Whiteboards" description="An open canvas for notes, shapes, connectors, drawings and pictures. With live boards on, others see changes and cursors at once; otherwise within a few seconds." />
        {live && <section className="crm-panel" aria-label="Live boards">
          <strong>Live boards: {live.enabled ? "on" : "off"}</strong>
          <p>{live.enabled ? "Changes, cursors and who is here arrive at once. If the connection drops, boards go back to checking every few seconds." : "Boards check for changes every few seconds. A manager can switch live boards on."}</p>
          {live.canChange && <button className="btn btn-secondary" type="button" onClick={async () => { const r = await run(() => api.brdSetLive(!live.enabled), live.enabled ? "Live boards switched off." : "Live boards switched on."); if (r) setLive(r); }}>{live.enabled ? "Switch off" : "Switch on"}</button>}
        </section>}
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
  const { user } = useAuth() || {};
  const selfEmail = (user?.email || "").toLowerCase();
  const [queue, setQueue] = useState(() => loadQueue(id));
  const queueRef = useRef(queue);
  const flushing = useRef(false);
  const fileInput = useRef(null);
  const fail = useCallback((e) => show(apiErrorMessage(e), "error"), [show]);

  // An answer can arrive late or out of order (a slow poll, a nudge and a poll at once). Never let an older version replace a newer one, or bring back what was removed.
  const gone = useRef(new Map());
  const merge = useCallback((list) => setEls((cur) => {
    const n = { ...cur };
    for (const e of list) {
      if (e.deleted) { delete n[e.id]; gone.current.set(e.id, Math.max(gone.current.get(e.id) || 0, e.rev || 0)); continue; }
      const held = n[e.id];
      if (held && !held.pending && (held.rev || 0) > (e.rev || 0)) continue;
      if (gone.current.has(e.id) && (e.rev || 0) <= gone.current.get(e.id)) continue;
      n[e.id] = e;
    }
    return n;
  }), []);
  useEffect(() => { api.brdOpen(id).then((b) => { setBoard(b); merge(b.elements); revRef.current = b.rev; setRev(b.rev); }).catch(fail); }, [id, merge, fail]);

  // Asks what changed since the last revision we know. "resync" means the board can't be patched (a restore elsewhere, or too much missed): start again from the full list.
  const poll = useCallback(async () => {
    try {
      const c = await api.brdChanges(id, revRef.current);
      if (c.resync) { gone.current.clear(); setEls((cur) => Object.fromEntries(Object.entries(cur).filter(([, e]) => e.pending))); }
      merge(c.elements);
      if (c.resync || c.rev > revRef.current) { revRef.current = c.rev; setRev(c.rev); }
      setBoard((b) => b && { ...b, voting: c.voting, timerEndsAt: c.timerEndsAt, title: c.title, live: c.live ?? b.live });
      return true;
    } catch { return false; }
  }, [id, merge]);

  const storeQueue = useCallback((q) => { queueRef.current = q; setQueue(q); saveQueue(id, q); }, [id]);
  const sendOp = useCallback((op) => (op.kind === "add" ? api.brdAdd(id, op.body) : op.kind === "patch" ? api.brdChange(id, op.eid, op.body) : api.brdRemove(id, op.eid)), [id]);
  // Sends what was kept while offline, in order. A change someone else got in front of is not forced: it is dropped and their version is shown.
  const flush = useCallback(async () => {
    if (flushing.current || !queueRef.current.length) return;
    flushing.current = true;
    try {
      const snapshot = queueRef.current;
      const { left, applied, dropped } = await flushQueue(snapshot, sendOp);
      for (const a of applied) {
        if (a.op.kind === "add") setEls((cur) => { const n = { ...cur }; delete n[`local-${a.op.body.opId}`]; return n; });
        if (a.op.kind === "remove") setEls((cur) => { const n = { ...cur }; delete n[a.op.eid]; return n; });
        else if (a.result?.id) merge([a.result]);
      }
      for (const d of dropped) {
        if (d.op.kind === "add") setEls((cur) => { const n = { ...cur }; delete n[`local-${d.op.body.opId}`]; return n; });
        if (d.current) merge([d.current]);
      }
      // Only what was handled leaves the queue. Anything added while this was running stays, and what is left carries the real ids learned here.
      const sent = new Set(snapshot.map((o) => o.qid)), keepLeft = new Map(left.map((o) => [o.qid, o]));
      storeQueue([...left, ...queueRef.current.filter((o) => !sent.has(o.qid))].filter((o, i, all) => all.findIndex((x) => x.qid === o.qid) === i).map((o) => keepLeft.get(o.qid) || o));
      if (dropped.length) {
        show(`${dropped.length} change${dropped.length > 1 ? "s" : ""} made while offline could not be applied (someone else changed the same thing, or it no longer exists). The board now shows the latest version.`, "error");
        gone.current.clear(); revRef.current = 0; // start again from the server's board so nothing stale is left on screen
      } else if (applied.length && !left.length) show("You are back online. Your changes were sent.", "success");
      await poll();
    } finally { flushing.current = false; }
  }, [sendOp, merge, show, storeQueue, poll]);
  const keep = useCallback((op0) => {
    const op = withQid(op0);
    storeQueue([...queueRef.current, op]);
    if (op.kind === "patch") { const { baseRev: _b, ...fields } = op.body; setEls((cur) => (cur[op.eid] ? { ...cur, [op.eid]: { ...cur[op.eid], ...fields } } : cur)); } show("You appear to be offline. The change is kept here and will be sent when the connection is back.", "info"); }, [storeQueue, show]);

  const live = useBoardLive(id, !!board?.live, { onChanged: poll, onReconnect: () => { poll(); flush(); } });
  const pollMs = board?.live && live.connected ? 30000 : 3000; // the socket does the work when it is up; polling stays as the safety net
  useEffect(() => {
    const t = setInterval(async () => { if (await poll()) flush(); }, pollMs);
    return () => clearInterval(t);
  }, [poll, flush, pollMs]);
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), 1000); return () => clearInterval(t); }, []); // the countdown moves every second whatever the polling rate
  useEffect(() => { const on = () => { flush(); }; window.addEventListener("online", on); return () => window.removeEventListener("online", on); }, [flush]);
  const others = useMemo(() => Object.entries(live.people).filter(([who]) => who.toLowerCase() !== selfEmail), [live.people, selfEmail]);
  useEffect(() => { if (panel && sel) api.brdComments(id).then(setComments).catch(() => {}); }, [panel, sel, id, rev]);

  const world = (ev) => { const r = svg.current.getBoundingClientRect(); return { x: (ev.clientX - r.left - view.x) / view.k, y: (ev.clientY - r.top - view.y) / view.k }; };
  const list = useMemo(() => Object.values(els).sort((a, b) => (a.layer || 0) - (b.layer || 0)), [els]);
  const canEdit = board?.canEdit;
  const save = async (fn, op) => {
    // an item that has not been sent yet is changed by changing the waiting "new item" itself
    if (op?.kind === "patch" && String(op.eid).startsWith("local-")) {
      const { baseRev: _b, ...fields } = op.body; const opId = String(op.eid).slice(6);
      storeQueue(queueRef.current.map((o) => (o.kind === "add" && o.body.opId === opId ? { ...o, body: { ...o.body, ...fields } } : o)));
      setEls((cur) => (cur[op.eid] ? { ...cur, [op.eid]: { ...cur[op.eid], ...fields } } : cur));
      return null;
    }
    // an item that already has changes waiting must not be overtaken by a newer one: they are sent in the order they were made
    if (op?.eid && queueRef.current.some((o) => o.eid === op.eid || (o.body && (o.body.from === op.eid || o.body.to === op.eid)))) { keep(op); return null; }
    try { const r = await fn(); return r; } catch (e) { if (op && isOffline(e)) { keep(op); return null; } if (e?.response?.status === 409 && e.response.data?.current) merge([e.response.data.current]); fail(e); return null; } };
  // A new item: shown at once. If we are offline it stays on screen (marked pending) and is sent later with the same operation id.
  const create = async (body) => {
    const withOp = { ...body, opId: newOpId() };
    // a connector to an item that has not been sent yet cannot be sent before it: it waits in the queue, behind it
    const waits = [body.from, body.to].some((x) => String(x || "").startsWith("local-"));
    const e = waits ? (keep({ kind: "add", body: withOp }), null) : await save(() => api.brdAdd(id, withOp), { kind: "add", body: withOp });
    if (e) merge([e]);
    else if (isPendingKept(withOp)) setEls((cur) => ({ ...cur, [`local-${withOp.opId}`]: { ...withOp, id: `local-${withOp.opId}`, rev: 0, layer: 9999, pending: true, w: withOp.w || 160, h: withOp.h || 80 } }));
    return e;
  };
  const isPendingKept = (b) => queueRef.current.some((o) => o.kind === "add" && o.body.opId === b.opId);

  const addAt = async (p) => {
    const base = { x: p.x, y: p.y };
    const body = tool === "STICKY" ? { type: "STICKY", ...base, w: 180, h: 120, color, text: "New note" }
      : tool === "TEXT" ? { type: "TEXT", ...base, w: 200, h: 40, text: "Text", color: "#ffffff" }
      : tool === "FRAME" ? { type: "FRAME", ...base, w: 500, h: 350, text: "Frame", color: "#f1f5f9" }
      : { type: "SHAPE", shape: tool, ...base, w: 160, h: 80, color, text: "" };
    const e = await create(body); if (e) { setSel(e.id); setTool("select"); }
  };

  const onDown = (ev) => {
    if (!canEdit && tool !== "select") return;
    const p = world(ev);
    if (tool === "PEN") { setPen([[p.x, p.y]]); ev.currentTarget.setPointerCapture?.(ev.pointerId); return; }
    if (["STICKY", "TEXT", "FRAME", "RECT", "ELLIPSE", "DIAMOND"].includes(tool)) { addAt(p); return; }
    if (tool === "select" && ev.target === svg.current) { setSel(null); setDrag({ pan: true, sx: ev.clientX, sy: ev.clientY, vx: view.x, vy: view.y }); }
  };
  const onMove = (ev) => {
    if (board?.live && svg.current) { const w = world(ev); live.sendCursor(w.x, w.y); }
    if (pen) setPen((a) => [...a, [world(ev).x, world(ev).y]]);
    else if (drag?.pan) setView({ ...view, x: drag.vx + ev.clientX - drag.sx, y: drag.vy + ev.clientY - drag.sy });
    else if (drag?.id) { const p = world(ev); setEls((c) => ({ ...c, [drag.id]: { ...c[drag.id], x: p.x - drag.dx, y: p.y - drag.dy } })); setDrag({ ...drag, moved: true }); }
  };
  const onUp = async () => {
    if (pen) { const pts = pen.filter((_, i) => i % 2 === 0 || i === pen.length - 1).slice(0, 800); setPen(null); if (pts.length >= 2) { await create({ type: "FREEHAND", points: pts.map(([x, y]) => [Math.round(x), Math.round(y)]), color: "#1e293b" }); } return; }
    if (drag?.id && drag.moved) { const e = els[drag.id]; const body = { baseRev: drag.baseRev, x: e.x, y: e.y }; const r = await save(() => api.brdChange(id, e.id, body), { kind: "patch", eid: e.id, body }); if (r) merge([r]); }
    setDrag(null);
  };
  const onElDown = (ev, e) => {
    ev.stopPropagation();
    if (tool === "CONNECTOR" && canEdit) {
      if (!from) setFrom(e.id);
      else if (from !== e.id) { create({ type: "CONNECTOR", from, to: e.id, color: "#475569" }); setFrom(null); setTool("select"); }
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

  const editText = async (e) => { if (!canEdit || e.locked || e.type === "CONNECTOR" || e.type === "FREEHAND") return; const text = window.prompt("Text", e.text || ""); if (text === null) return; const body = { baseRev: e.rev, text }; const r = await save(() => api.brdChange(id, e.id, body), { kind: "patch", eid: e.id, body }); if (r) merge([r]); else if (queueRef.current.some((o) => o.kind === "patch" && o.eid === e.id && o.body.text === text)) setEls((c) => ({ ...c, [e.id]: { ...c[e.id], text } })); };
  const patch = async (e, body0) => { const body = { baseRev: e.rev, ...body0 }; const r = await save(() => api.brdChange(id, e.id, body), { kind: "patch", eid: e.id, body }); if (r) merge([r]); };
  const remove = async (e) => {
    if (e.pending) { setEls((c) => { const n = { ...c }; delete n[e.id]; return n; }); storeQueue(queueRef.current.filter((o) => !(o.kind === "add" && `local-${o.body.opId}` === e.id) && o.eid !== e.id && o.body?.from !== e.id && o.body?.to !== e.id)); setEls((c) => Object.fromEntries(Object.entries(c).filter(([, x]) => x.from !== e.id && x.to !== e.id))); setSel(null); return; }
    const r = await save(() => api.brdRemove(id, e.id), { kind: "remove", eid: e.id });
    if (r || queueRef.current.some((o) => o.kind === "remove" && o.eid === e.id)) { setEls((c) => { const n = { ...c }; delete n[e.id]; return n; }); setSel(null); }
  };
  // A picture: uploaded to the file library (so it keeps the library's permissions), then placed on the board at the middle of the view.
  const addPicture = async (file) => {
    if (!file) return;
    if (!IMAGE_TYPES.includes(file.type)) { show("Choose a PNG, JPEG, GIF or WebP picture.", "error"); return; }
    if (file.size > 10 * 1024 * 1024) { show("Pictures can be at most 10 MB.", "error"); return; }
    try {
      const up = await api.uploadFile(file, { description: `Whiteboard picture: ${board.title}` });
      const r = svg.current.getBoundingClientRect();
      const x = (r.width / 2 - view.x) / view.k, y = (r.height / 2 - view.y) / view.k;
      const dims = await new Promise((resolve) => { const u = URL.createObjectURL(file); const im = new Image(); im.onload = () => { resolve([im.naturalWidth, im.naturalHeight]); URL.revokeObjectURL(u); }; im.onerror = () => { resolve([240, 160]); URL.revokeObjectURL(u); }; im.src = u; });
      const k = Math.min(1, 400 / Math.max(dims[0] || 240, dims[1] || 160));
      const e = await create({ type: "IMAGE", fileId: up.id, x: Math.round(x - 100), y: Math.round(y - 70), w: Math.max(20, Math.round((dims[0] || 240) * k)), h: Math.max(20, Math.round((dims[1] || 160) * k)) });
      if (e) setSel(e.id);
    } catch (e) { fail(e); }
  };
  const exportSvg = () => { const s = svg.current.cloneNode(true); s.setAttribute("xmlns", "http://www.w3.org/2000/svg"); const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([s.outerHTML], { type: "image/svg+xml" })); a.download = `${board.title}.svg`; a.click(); };
  const exportPng = async () => { try { const blob = await svgToPng(svg.current); const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = `${board.title}.png`; a.click(); } catch (e) { show(e?.message || "The picture could not be made.", "error"); } };
  const tidy = async () => {
    if (!selected || selected.type === "CONNECTOR") { show("Select the box to start from, then tidy.", "error"); return; }
    const moves = treeLayout(els, selected.id);
    if (!moves.length) { show("Nothing connected to this box needs moving.", "info"); return; }
    for (const m of moves) { const cur = els[m.id]; const body = { baseRev: cur.rev, x: m.x, y: m.y }; const r = await save(() => api.brdChange(id, m.id, body), { kind: "patch", eid: m.id, body }); if (r) merge([r]); }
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
        {canEdit && <><button type="button" className="btn btn-secondary" onClick={() => fileInput.current?.click()}>Picture</button><input ref={fileInput} type="file" accept={IMAGE_TYPES.join(",")} aria-label="Choose a picture" style={{ display: "none" }} onChange={(ev) => { addPicture(ev.target.files?.[0]); ev.target.value = ""; }} /></>}
        {canEdit && COLORS.map((c) => <button key={c} type="button" aria-label={`Colour ${c}`} aria-pressed={color === c} onClick={() => { setColor(c); if (selected && selected.type !== "CONNECTOR") patch(selected, { color: c }); }} style={{ width: 24, height: 24, background: c, border: color === c ? "2px solid #000" : "1px solid #94a3b8", borderRadius: 4 }} />)}
        <button className="btn btn-secondary" type="button" onClick={() => setPanel(!panel)}>{panel ? "Hide panel" : "More"}</button>
        {frames.length > 0 && <button className="btn btn-secondary" type="button" onClick={() => goFrame(0)}>Present</button>}
        {board.live && <span role="status" style={{ alignSelf: "center", fontSize: 13 }}>{live.connected ? "Live" : "Live (reconnecting; checking every few seconds)"}</span>}
        {others.length > 0 && <span aria-label="People here" style={{ display: "inline-flex", gap: 4, alignSelf: "center" }}>{others.map(([who]) => <span key={who} title={who} style={{ background: colourOf(who), color: "#fff", borderRadius: 12, padding: "1px 8px", fontSize: 12 }}>{who.split("@")[0]}</span>)}</span>}
        {queue.length > 0 && <strong role="status" style={{ alignSelf: "center", color: "#b45309" }}>{queue.length} change{queue.length > 1 ? "s" : ""} waiting to be sent</strong>}
        {left !== null && <strong role="timer" aria-live="off">{Math.floor(left / 60)}:{String(left % 60).padStart(2, "0")}</strong>}
      </div>
      {from && <p role="status">Now click the item to connect to.</p>}
      <div style={{ display: "flex", gap: 12 }}>
        <svg ref={svg} role="application" aria-label="Whiteboard canvas" width="100%" height={present !== null ? "85vh" : 560} style={{ background: "#f8fafc", border: "1px solid #cbd5e1", borderRadius: 6, touchAction: "none", flex: 1, cursor: tool === "select" ? "default" : "crosshair" }}
          onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onWheel={onWheel}>
          <defs><marker id="arr" markerWidth="10" markerHeight="8" refX="9" refY="4" orient="auto"><path d="M0,0 L10,4 L0,8 z" fill="#475569" /></marker></defs>
          <g transform={`translate(${view.x} ${view.y}) scale(${view.k})`}>
            {list.map((e) => <Item key={e.id} boardId={id} e={e} els={els} selected={sel === e.id} votes={v && !v.open ? v.totals?.[e.id] : v?.mine?.[e.id]} onDown={(ev) => onElDown(ev, e)} onDouble={() => editText(e)} />)}
            {others.filter(([, p]) => p.x !== undefined).map(([who, p]) => <g key={who} transform={`translate(${p.x} ${p.y})`} style={{ pointerEvents: "none" }}><path d="M0,0 L0,16 L4,12 L8,20 L11,19 L7,11 L13,11 z" fill={colourOf(who)} /><text x="14" y="26" fontSize="12" fill={colourOf(who)}>{who.split("@")[0]}</text></g>)}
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

function Item({ boardId, e, els, selected, votes, onDown, onDouble }) {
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
  if (e.type === "IMAGE") return <ImageItem boardId={boardId} e={e} common={common} ring={ring} label={label} />;
  if (e.type === "SHAPE") {
    const s = e.shape === "ELLIPSE" ? <ellipse cx={e.x + e.w / 2} cy={e.y + e.h / 2} rx={e.w / 2} ry={e.h / 2} fill={e.color} {...ring} /> : e.shape === "DIAMOND" ? <polygon points={`${e.x + e.w / 2},${e.y} ${e.x + e.w},${e.y + e.h / 2} ${e.x + e.w / 2},${e.y + e.h} ${e.x},${e.y + e.h / 2}`} fill={e.color} {...ring} /> : <rect x={e.x} y={e.y} width={e.w} height={e.h} rx="6" fill={e.color} {...ring} />;
    return <g {...common}>{s}{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
  }
  if (e.type === "TEXT") return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill="transparent" stroke={selected ? "#4f46e5" : "none"} />{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
  return <g {...common}><rect x={e.x} y={e.y} width={e.w} height={e.h} fill={e.color} {...ring} />{label(e.x, e.y, e.w, e.h, e.text)}{badge}</g>;
}

function ImageItem({ boardId, e, common, ring, label }) {
  const [src, setSrc] = useState(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (e.pending) return undefined;
    let off = false; setFailed(false);
    pictureOf(boardId, e.id, e.fileId).then((u) => { if (!off) setSrc(u); }).catch(() => { if (!off) setFailed(true); });
    return () => { off = true; };
  }, [boardId, e.id, e.fileId, e.pending]);
  return <g {...common}>
    <rect x={e.x} y={e.y} width={e.w} height={e.h} fill="#e2e8f0" {...ring} />
    {src ? <image href={src} x={e.x} y={e.y} width={e.w} height={e.h} preserveAspectRatio="xMidYMid meet" /> : label(e.x, e.y, e.w, e.h, e.pending ? "Waiting to be sent" : failed ? "Picture not available" : "Loading picture…")}
  </g>;
}
