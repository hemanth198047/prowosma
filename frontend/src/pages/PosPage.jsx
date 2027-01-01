import { useCallback, useEffect, useRef, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import { saveBlob } from "./crm/download";
import * as api from "../api/ops";

const QUEUE_KEY = "prowosma.pos.queue";
const readQueue = () => { try { return JSON.parse(localStorage.getItem(QUEUE_KEY) || "[]"); } catch { return []; } };
const writeQueue = (q) => { try { localStorage.setItem(QUEUE_KEY, JSON.stringify(q)); } catch { /* storage full or blocked */ } };
const uid = () => (crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(16).slice(2)}`);

/** The till. A sale made while the connection is down is kept on this device and sent again later; each sale carries its own id, so it is recorded once. */
export default function PosPage() {
  const [tab, setTab] = useState("till");
  const [state, reload] = usePage(async () => { const me = await api.cmMe(); if (!me.manager) return { me }; const [registers, shifts] = await Promise.all([api.posRegisters(), api.posShifts()]); return { me, registers, shifts }; });
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Point of sale" flag="commerce" onRetry={reload}>{({ me, registers, shifts }) => !me.manager ? <div className="crm-page"><div className="empty-state"><h2>Cashiers only</h2><p>Ask an admin to make you a manager of the shop module.</p></div></div> : (
      <div className="acc-page">
        <PageHeader title="Point of sale" description="Cashier screen. Card and UPI payments are recorded here after the money is taken on your own terminal. Receipts print as plain text through the browser; printer-specific commands are not built." />
        <Tabs tabs={[["till", "Till"], ["shifts", "Shifts and cash"], ["cards", "Gift cards and customers"], ["setup", "Registers"]]} value={tab} onChange={setTab} />
        {tab === "till" && <Till registers={registers} shifts={shifts} run={run} busy={busy} reload={reload} />}
        {tab === "shifts" && <Shifts shifts={shifts} run={run} busy={busy} />}
        {tab === "cards" && <Cards run={run} busy={busy} />}
        {tab === "setup" && <><Form title="New register" fields={[{ k: "name", label: "Name", req: true }, { k: "storeId", label: "Store id", req: true }, { k: "warehouseId", label: "Warehouse id", req: true }]} submit="Add register" busy={busy} onSubmit={(b) => run(() => api.posAddRegister(b), "Register added.")} /><Table rows={registers} cols={[["name", "Register"], ["status", "Status"], ["storeId", "Store"], ["warehouseId", "Warehouse"], ["terminal", "Card machine", (r) => r.terminal || "NONE"]]} actions={(r) => <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const t = window.prompt("Card machine for this register: NONE or TEST (TEST approves without moving money; a real machine isn't connected)", r.terminal || "NONE"); if (t) run(() => api.posTerminal(r.id, t.trim().toUpperCase()), "Saved."); }}>Card machine</button>} /></>}
      </div>
    )}</Gate>
  );
}

function Till({ registers, shifts, run, busy, reload }) {
  const { show } = useToast();
  const open = shifts.filter((s) => s.status === "OPEN");
  const [sid, setSid] = useState(open[0]?.id || "");
  const shift = shifts.find((s) => s.id === sid);
  const [q, setQ] = useState("");
  const [found, setFound] = useState([]);
  const [cart, setCart] = useState([]);
  const [pays, setPays] = useState([]);
  const [pay, setPay] = useState({ method: "CASH", amount: "", code: "" });
  const [email, setEmail] = useState("");
  const [reason, setReason] = useState("");
  const [receipt, setReceipt] = useState(null);
  const [lastSale, setLastSale] = useState(null);
  const [queue, setQueue] = useState(readQueue);
  const input = useRef(null);
  const total = cart.reduce((s, l) => s + l.price * l.quantity * (1 - (Number(l.discountPercent) || 0) / 100), 0);
  const paid = pays.reduce((s, p) => s + Number(p.amount), 0);

  const search = async (e) => { e.preventDefault(); if (!shift) return; try { const r = await api.posLookup(shift.registerId, q.trim()); if (r.length === 1 && (r[0].sku.toLowerCase() === q.trim().toLowerCase() || r[0].barcode === q.trim())) { add(r[0]); setFound([]); } else setFound(r); setQ(""); } catch (x) { show(apiErrorMessage(x), "error"); } };
  const add = (p) => setCart((c) => (c.find((l) => l.variantId === p.variantId) ? c.map((l) => (l.variantId === p.variantId ? { ...l, quantity: l.quantity + 1 } : l)) : [...c, { ...p, quantity: 1, discountPercent: 0 }]));
  const flush = useCallback(async () => {
    const q0 = readQueue(); if (!q0.length) return;
    const left = [];
    for (const s of q0) { try { await api.posSale(s); } catch (e) { if (!e?.response) left.push(s); else if (e.response.status >= 500) left.push(s); else show(`A saved sale was refused: ${apiErrorMessage(e)}`, "error"); } }
    writeQueue(left); setQueue(left); if (left.length < q0.length) reload();
  }, [reload, show]);
  useEffect(() => { window.addEventListener("online", flush); const t = setInterval(flush, 30000); return () => { window.removeEventListener("online", flush); clearInterval(t); }; }, [flush]);

  const complete = async () => {
    const body = { sessionId: sid, clientId: uid(), customerEmail: email || undefined, discountReason: reason || undefined, lines: cart.map((l) => ({ productId: l.productId, variantId: l.variantId, quantity: l.quantity, discountPercent: l.discountPercent || 0 })), payments: pays.map((p) => ({ method: p.method, amount: p.amount, code: p.code || undefined, reference: p.reference, ...(p.terminal ? { terminal: true } : {}) })) };
    try {
      const r = await api.posSale(body); show(`Sale ${r.number} done.`, "success"); const rc = await api.posReceipt(r.id); setReceipt(rc.text); setLastSale(r.id); setCart([]); setPays([]); setEmail(""); setReason("");
    } catch (e) {
      if (!e?.response) { const qn = [...readQueue(), { ...body, offline: true }]; writeQueue(qn); setQueue(qn); show("No connection. The sale is saved on this device and will be sent when you're back online. Stock and totals are checked then.", "success"); setCart([]); setPays([]); }
      else show(apiErrorMessage(e), "error");
    }
  };

  if (!open.length) return (
    <div><p>No shift is open. Open a register to start selling.</p>
      {registers.filter((r) => r.status === "CLOSED").map((r) => <button key={r.id} className="btn" type="button" disabled={busy} onClick={() => { const f = window.prompt(`Cash in the drawer at the start of the shift (${r.name})`, "0"); if (f !== null) run(() => api.posOpen(r.id, { openingFloat: f }), "Shift opened."); }}>Open {r.name}</button>)}
    </div>
  );
  return (
    <div>
      {queue.length > 0 && <p role="status"><strong>{queue.length} sale(s) saved on this device waiting to be sent.</strong> <button className="btn btn-secondary" type="button" onClick={flush}>Send now</button></p>}
      {open.length > 1 && <label>Shift <select value={sid} onChange={(e) => setSid(e.target.value)}>{open.map((s) => <option key={s.id} value={s.id}>{s.registerName}</option>)}</select></label>}
      <form onSubmit={search} style={{ display: "flex", gap: 6 }}><input ref={input} aria-label="Scan barcode or search" placeholder="Scan a barcode, or type a name or SKU, then Enter" value={q} onChange={(e) => setQ(e.target.value)} style={{ flex: 1 }} autoFocus /><button className="btn" type="submit">Find</button></form>
      {found.length > 0 && <Table rows={found.map((f) => ({ ...f, id: f.variantId }))} cols={[["title", "Item"], ["sku", "SKU"], ["price", "Price"], ["available", "In stock"]]} actions={(p) => <button className="btn" type="button" onClick={() => { add(p); setFound([]); input.current?.focus(); }}>Add</button>} />}
      <Table title="Bill" rows={cart.map((l) => ({ ...l, id: l.variantId }))} cols={[["title", "Item"], ["price", "Price"], ["quantity", "Qty", (l) => <input type="number" min="1" aria-label={`Quantity of ${l.title}`} style={{ width: 60 }} value={l.quantity} onChange={(e) => setCart(cart.map((x) => (x.variantId === l.variantId ? { ...x, quantity: Math.max(1, Number(e.target.value) || 1) } : x)))} />], ["discountPercent", "Discount %", (l) => <input type="number" min="0" max="100" aria-label={`Discount on ${l.title}`} style={{ width: 60 }} value={l.discountPercent} onChange={(e) => setCart(cart.map((x) => (x.variantId === l.variantId ? { ...x, discountPercent: e.target.value } : x)))} />]]}
        actions={(l) => <button className="btn btn-secondary" type="button" onClick={() => setCart(cart.filter((x) => x.variantId !== l.variantId))}>Remove</button>} empty="Scan or search to add items." />
      {cart.some((l) => Number(l.discountPercent) > 0) && <label>Reason for the discount <input value={reason} onChange={(e) => setReason(e.target.value)} /></label>}
      <p><strong>Items total (before tax): {total.toFixed(2)}</strong> Tax is added by the server according to the store's setting. Paid so far: {paid.toFixed(2)}</p>
      <label>Customer email (for store credit, points and returns) <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} /></label>
      <div className="crm-panel" style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
        <select aria-label="Payment method" value={pay.method} onChange={(e) => setPay({ ...pay, method: e.target.value })}>{["CASH", "CARD", "UPI", "GIFT_CARD", "STORE_CREDIT", "LOYALTY"].map((m) => <option key={m}>{m}</option>)}</select>
        <input aria-label="Amount" type="number" step="0.01" placeholder="Amount" value={pay.amount} onChange={(e) => setPay({ ...pay, amount: e.target.value })} />
        {pay.method === "GIFT_CARD" && <input aria-label="Gift card code" placeholder="Gift card code" value={pay.code} onChange={(e) => setPay({ ...pay, code: e.target.value })} />}
        {["CARD", "UPI"].includes(pay.method) && <input aria-label="Reference" placeholder="Terminal reference" value={pay.reference || ""} onChange={(e) => setPay({ ...pay, reference: e.target.value })} />}
        {pay.method === "CARD" && <label><input type="checkbox" checked={!!pay.terminal} onChange={(e) => setPay({ ...pay, terminal: e.target.checked })} /> Take it on the card machine</label>}
        <button className="btn btn-secondary" type="button" onClick={() => { if (pay.amount) { setPays([...pays, pay]); setPay({ method: "CASH", amount: "", code: "" }); } }}>Add payment</button>
      </div>
      {pays.map((p, i) => <p key={i}>{p.method}: {p.amount} <button className="btn btn-secondary" type="button" onClick={() => setPays(pays.filter((_, j) => j !== i))}>Remove</button></p>)}
      <button className="btn" type="button" disabled={!cart.length || !pays.length} onClick={complete}>Complete sale</button>
      {receipt && <div className="crm-panel"><pre aria-label="Receipt" style={{ fontFamily: "monospace" }}>{receipt}</pre>{lastSale && <button className="btn btn-secondary" type="button" onClick={async () => { try { saveBlob(await api.posReceiptEscpos(lastSale), "receipt.escpos"); } catch (e) { show(apiErrorMessage(e), "error"); } }}>Download printer file (ESC/POS)</button>}<button className="btn" type="button" onClick={() => { const w = window.open("", "_blank", "width=380,height=600"); if (w) { w.document.write(`<pre style="font:12px monospace">${receipt.replace(/[<&]/g, (c) => (c === "<" ? "&lt;" : "&amp;"))}</pre>`); w.document.close(); w.print(); } }}>Print</button> <button className="btn btn-secondary" type="button" onClick={() => setReceipt(null)}>Close</button></div>}
    </div>
  );
}

function Shifts({ shifts, run, busy }) {
  const [sel, setSel] = useState(null);
  const [state, reload] = usePage(() => (sel ? api.posShift(sel) : Promise.resolve(null)), [sel]);
  const [run2] = useRun(reload);
  const [sales, setSales] = useState([]);
  useEffect(() => { if (sel) api.posSales(sel).then(setSales).catch(() => {}); }, [sel, state.data]);
  const s = state.data;
  return (
    <div>
      <Table rows={shifts} cols={[["registerName", "Register"], ["openedBy", "Opened by"], ["createdAt", "Opened"], ["status", "Status"], ["variance", "Cash difference"]]} actions={(x) => <button className="btn btn-secondary" type="button" onClick={() => setSel(x.id)}>Report</button>} />
      {s && <div className="crm-panel">
        <Kv data={s} labels={{ salesCount: "Sales", salesTotal: "Sales total", cashSales: "Cash taken (after change)", cashRefunds: "Cash refunded", paidIn: "Cash paid in", paidOut: "Cash paid out", openingFloat: "Opening cash", expectedCash: "Cash that should be in the drawer", countedCash: "Counted", variance: "Difference", salesNeedingReview: "Sales to review (stock ran short)" }} />
        <Table rows={Object.entries(s.byMethod || {}).map(([k, v]) => ({ id: k, method: k, amount: v }))} cols={[["method", "Method"], ["amount", "Amount"]]} />
        {s.status === "OPEN" && <>
          <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const direction = window.prompt("IN or OUT", "OUT"); const amount = direction && window.prompt("Amount"); const reason = amount && window.prompt("Reason"); if (reason) run2(() => api.posCash(s.id, { direction, amount, reason }), "Recorded."); }}>Cash in or out</button>
          <button className="btn" type="button" disabled={busy} onClick={() => { const countedCash = window.prompt(`Count the cash. It should be ${s.expectedCash}. How much is there?`); if (countedCash !== null) { const d = Number(countedCash) - Number(s.expectedCash); const note = d !== 0 ? window.prompt(`That is ${d.toFixed(2)} different. Why?`) : undefined; run(() => api.posClose(s.id, { countedCash, note }), "Shift closed."); setSel(null); } }}>Close shift</button></>}
        <Table title="Sales" rows={sales} cols={[["number", "Sale"], ["total", "Total"], ["customerEmail", "Customer"], ["cashier", "Cashier"], ["needsReview", "Review"], ["offline", "Offline"]]}
          actions={(x) => s.status === "OPEN" && <button className="btn btn-secondary" type="button" onClick={() => { const variantId = window.prompt("Variant id to return"); const quantity = variantId && window.prompt("How many?"); const refundTo = quantity && window.prompt("CASH or STORE_CREDIT", "STORE_CREDIT"); const reason = refundTo && window.prompt("Reason"); if (reason) run2(() => api.posReturn(x.id, { sessionId: s.id, refundTo, reason, lines: [{ variantId, quantity }] }), "Return done."); }}>Return</button>} />
      </div>}
    </div>
  );
}

function Cards({ run, busy }) {
  const [info, setInfo] = useState(null);
  return (
    <div>
      <Form title="Sell a gift card" fields={[{ k: "amount", label: "Amount", type: "number", req: true }, { k: "paymentNote", label: "How it was paid for", req: true }]} submit="Issue gift card" busy={busy} onSubmit={async (b) => { const r = await run(() => api.posIssueGift(b), "Gift card issued."); if (r && r.code) setInfo(`Code ${r.code}, balance ${r.balance}. Shown only once.`); return !!r; }} />
      {info && <p role="status"><strong>{info}</strong></p>}
      <Form title="Check a gift card" fields={[{ k: "code", label: "Code", req: true }]} submit="Check" busy={busy} onSubmit={async (b) => { const r = await run(() => api.posGiftBalance(b.code)); if (r && r.balance !== undefined) setInfo(`Balance ${r.balance} (${r.status})`); return !!r; }} />
      <Form title="Look up a customer" fields={[{ k: "email", label: "Email", type: "email", req: true }]} submit="Look up" busy={busy} onSubmit={async (b) => { const r = await run(() => api.posCustomer(b.email)); if (r && r.email) setInfo(`${r.email}: store credit ${r.storeCredit}, points ${r.points}`); return !!r; }} />
    </div>
  );
}
