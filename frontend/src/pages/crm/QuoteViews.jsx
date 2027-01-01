import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { downloadQuotePdf, cancelAcceptanceLink, contractFromQuote, createAcceptanceLink, createRecord, emailQuote, getAcceptanceLinks, getPriceBooks, getRecord, listRecords, quoteAction, updateRecord } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";
import { saveBlob } from "./download";
import QuoteProviderSign from "./QuoteProviderSign";

const blankLine = () => ({ description: "", quantity: "1", unitPrice: "", discountPct: "0", taxPct: "0" });

/** Quotes of one deal, with a builder for a new one. */
export function DealQuotes({ deal, can }) {
  const [quotes, setQuotes] = useState(null);
  const [building, setBuilding] = useState(false);
  const load = useCallback(() => listRecords("quotes", { dealId: deal.id, size: 50 }).then((r) => setQuotes(r.items)).catch(() => setQuotes([])), [deal.id]);
  useEffect(() => { load(); }, [load]);
  if (!can("QUOTE", "READ")) return null;
  return (
    <section className="crm-panel" aria-label="Quotes">
      <h3>Quotes</h3>
      {quotes && quotes.length === 0 && <p className="crm-muted">No quotes yet.</p>}
      <ul className="crm-timeline">
        {(quotes || []).map((q) => <li key={q.id}><Link to={`/crm/quotes/${q.id}`}>{q.number}</Link> · {q.status.replace("_", " ")} · {money(q.total, q.currency)}</li>)}
      </ul>
      {can("QUOTE", "CREATE") && deal.status === "OPEN" && !building && <button type="button" className="btn-secondary" onClick={() => setBuilding(true)}>New quote</button>}
      {building && <QuoteBuilder deal={deal} onClose={() => setBuilding(false)} onSaved={() => { setBuilding(false); load(); }} />}
    </section>
  );
}

export function QuoteBuilder({ deal, quote, onClose, onSaved }) {
  const [lines, setLines] = useState(quote ? quote.lines.map((l) => ({ ...l, quantity: String(l.quantity), unitPrice: String(l.unitPrice), discountPct: String(l.discountPct ?? 0), taxPct: String(l.taxPct ?? 0) })) : [blankLine()]);
  const [validUntil, setValidUntil] = useState(quote?.validUntil || "");
  const [priceBookId, setPriceBookId] = useState(quote?.priceBookId || "");
  const [books, setBooks] = useState([]);
  useEffect(() => { getPriceBooks(true).then(setBooks).catch(() => setBooks([])); }, []);
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const set = (i, k, v) => setLines(lines.map((l, j) => (j === i ? { ...l, [k]: v } : l)));
  const body = () => ({
    dealId: deal?.id || quote.dealId, currency: quote?.currency || deal?.currency || "INR",
    ...(validUntil ? { validUntil } : {}), priceBookId: priceBookId || null,
    lines: lines.map((l) => ({ description: l.description.trim(), quantity: Number(l.quantity), unitPrice: Number(l.unitPrice), discountPct: Number(l.discountPct || 0), taxPct: Number(l.taxPct || 0) })),
  });
  const submit = async (e) => {
    e.preventDefault(); setSaving(true); setError("");
    try { quote ? await updateRecord("quotes", quote.id, body()) : await createRecord("quotes", body()); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't save the quote.")); } finally { setSaving(false); }
  };
  return (
    <form className="crm-convert" aria-label="Quote builder" onSubmit={submit}>
      {lines.map((l, i) => (
        <div key={i} className="crm-line">
          <input aria-label={`Line ${i + 1} description`} placeholder="What is being sold" value={l.description} onChange={(e) => set(i, "description", e.target.value)} required />
          <input aria-label={`Line ${i + 1} quantity`} type="number" min="0" step="any" value={l.quantity} onChange={(e) => set(i, "quantity", e.target.value)} required />
          <input aria-label={`Line ${i + 1} price`} type="number" min="0" step="any" placeholder="Price" value={l.unitPrice} onChange={(e) => set(i, "unitPrice", e.target.value)} required />
          <input aria-label={`Line ${i + 1} discount %`} type="number" min="0" max="100" step="any" placeholder="Disc %" value={l.discountPct} onChange={(e) => set(i, "discountPct", e.target.value)} />
          <input aria-label={`Line ${i + 1} tax %`} type="number" min="0" max="100" step="any" placeholder="Tax %" value={l.taxPct} onChange={(e) => set(i, "taxPct", e.target.value)} />
          {lines.length > 1 && <button type="button" className="btn-secondary" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>Remove</button>}
        </div>
      ))}
      <button type="button" className="btn-secondary" onClick={() => setLines([...lines, blankLine()])}>Add line</button>
      {books.length > 0 && <label className="crm-field"><span>Price book (optional)</span><select value={priceBookId} onChange={(e) => setPriceBookId(e.target.value)}><option value="">None: use the prices typed here</option>{books.map((b) => <option key={b.id} value={b.id}>{b.name} ({b.currency})</option>)}</select></label>}
      <label className="crm-field"><span>Valid until</span><input type="date" value={validUntil} onChange={(e) => setValidUntil(e.target.value)} /></label>
      <p className="crm-muted">Totals and tax are worked out when you save. Discounts above 15% need approval before the quote can be sent.</p>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions"><button type="submit" className="btn-primary" disabled={saving}>{saving ? "Saving…" : "Save quote"}</button><button type="button" className="btn-secondary" onClick={onClose}>Cancel</button></div>
    </form>
  );
}

const NEXT = {
  DRAFT: [["submit", "Submit", "QUOTE:UPDATE"]],
  PENDING_APPROVAL: [["approve", "Approve", "QUOTE:APPROVE"], ["reject", "Reject…", "QUOTE:APPROVE", "reason"], ["reopen", "Reopen", "QUOTE:UPDATE"]],
  APPROVED: [["sent", "Mark as sent", "QUOTE:UPDATE"], ["reopen", "Reopen", "QUOTE:UPDATE"]],
  SENT: [["accept", "Customer accepted", "QUOTE:UPDATE"], ["decline", "Customer declined…", "QUOTE:UPDATE", "reason"], ["reopen", "Reopen", "QUOTE:UPDATE"]],
  REJECTED: [["reopen", "Reopen", "QUOTE:UPDATE"]], DECLINED: [["reopen", "Reopen", "QUOTE:UPDATE"]], EXPIRED: [["reopen", "Reopen", "QUOTE:UPDATE"]],
};

export function QuoteRecord() {
  const { id } = useParams();
  const { can } = useOutletContext();
  const { show } = useToast();
  const navigate = useNavigate();
  const [q, setQ] = useState(null);
  const [error, setError] = useState("");
  const [editing, setEditing] = useState(false);
  const [ask, setAsk] = useState(null);
  const [reason, setReason] = useState("");
  const [contract, setContract] = useState(false);
  const load = useCallback(() => getRecord("quotes", id).then((r) => { setQ(r); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't open this quote."))), [id]);
  useEffect(() => { load(); }, [load]);

  if (error) return <div className="empty-state" role="alert"><h2>Can't open this quote</h2><p>{error}</p><Link to="/crm/quotes">Back to quotes</Link></div>;
  if (!q) return <p role="status">Loading…</p>;

  const run = async (action, body) => {
    try { setQ(await quoteAction(id, action, body)); setAsk(null); setReason(""); show("Done", "success"); }
    catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); }
  };
  const allowed = (NEXT[q.status] || []).filter(([, , perm]) => { const [o, a] = perm.split(":"); return can(o, a); });

  return (
    <article className="crm-record" aria-label={q.number}>
      <p><Link to="/crm/quotes">← Quotes</Link> · <Link to={`/crm/deals/${q.dealId}`}>Deal</Link></p>
      <h2>{q.number} <span className="crm-muted">{q.status.replace("_", " ")}</span></h2>
      {q.needsApproval && q.status !== "APPROVED" && q.status !== "SENT" && q.status !== "ACCEPTED" && <p role="status">Discount of up to {q.maxDiscountPct}% needs approval before this can be sent.</p>}
      {q.status === "PENDING_APPROVAL" && q.approvalsRequired > 1 && (
        <p role="status">Approval {q.approvals?.length || 0} of {q.approvalsRequired}{q.approvals?.length ? ` · approved by ${q.approvals.map((a) => a.by).join(", ")}` : ""}. A second, different approver is needed for a discount this large.{(() => { const st = Array.isArray(q.approvalStages) ? q.approvalStages[q.approvals?.length || 0] : null; return st ? ` Next step: ${st.name}${Array.isArray(st.approvers) && st.approvers.length ? ` (${st.approvers.join(", ")})` : ""}.` : ""; })()}</p>
      )}
      {q.rejectionReason && <p role="status">Needs changes: {q.rejectionReason}</p>}
      {editing ? <QuoteBuilder quote={q} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); show("Quote saved", "success"); load(); }} /> : (
        <table className="crm-table" aria-label="Quote lines">
          <thead><tr><th>Item</th><th>Qty</th><th>Price</th><th>Disc %</th><th>Tax</th><th>Net</th></tr></thead>
          <tbody>
            {q.lines.map((l, i) => <tr key={i}><td>{l.description}</td><td>{l.quantity}</td><td>{money(l.unitPrice, q.currency)}</td><td>{l.discountPct}</td><td>{money(l.taxAmount, q.currency)}</td><td>{money(l.netAmount, q.currency)}</td></tr>)}
          </tbody>
          <tfoot>
            <tr><td colSpan={5}>Subtotal</td><td>{money(q.subtotal, q.currency)}</td></tr>
            <tr><td colSpan={5}>Tax</td><td>{money(q.taxTotal, q.currency)}</td></tr>
            <tr><th colSpan={5} scope="row">Total</th><th>{money(q.total, q.currency)}</th></tr>
          </tfoot>
        </table>
      )}
      <div className="crm-actions">
        {q.status === "DRAFT" && can("QUOTE", "UPDATE") && !editing && <button type="button" className="btn-secondary" onClick={() => setEditing(true)}>Edit lines</button>}
        {allowed.map(([action, label, , needs]) => needs
          ? <button key={action} type="button" className="btn-secondary" onClick={() => setAsk(action)}>{label}</button>
          : <button key={action} type="button" className={action === "submit" || action === "approve" ? "btn-primary" : "btn-secondary"} onClick={() => run(action)}>{label}</button>)}
        {q.status === "ACCEPTED" && !q.contractId && can("CONTRACT", "CREATE") && <button type="button" className="btn-primary" onClick={() => setContract(true)}>Create contract</button>}
        {q.contractId && <Link to={`/crm/contracts/${q.contractId}`}>View contract</Link>}
        <button type="button" className="btn-secondary" onClick={async () => { try { saveBlob(await downloadQuotePdf(q.id), `Quote-${q.number || q.id}.pdf`); } catch (e) { show(apiErrorMessage(e, "The PDF could not be made."), "error"); } }}>Download PDF</button>
      </div>
      {q.status === "APPROVED" && can("QUOTE", "UPDATE") && <EmailQuote quote={q} onSent={(r) => { setQ(r); show("E-mail sent and quote marked as sent", "success"); }} />}
      {q.status === "SENT" && <p className="crm-muted">"Mark as sent" only records that you sent it yourself. Use "Send by e-mail" on an approved quote to have Prowosma send it.</p>}
      {q.status === "SENT" && can("QUOTE", "UPDATE") && <AcceptanceLinks quoteId={q.id} onDecided={load} />}
      {q.status === "SENT" && can("QUOTE", "UPDATE") && <QuoteProviderSign quoteId={q.id} onDecided={load} />}
      {ask && (
        <span className="crm-lost">
          <input aria-label="Reason" placeholder="Reason" value={reason} onChange={(e) => setReason(e.target.value)} />
          <button type="button" className="btn-primary" disabled={!reason.trim()} onClick={() => run(ask, { reason: reason.trim() })}>Confirm</button>
          <button type="button" className="btn-secondary" onClick={() => setAsk(null)}>Cancel</button>
        </span>
      )}
      {contract && <ContractForm quote={q} onClose={() => setContract(false)} onCreated={(c) => navigate(`/crm/contracts/${c.id}`)} />}
    </article>
  );
}

function ContractForm({ quote, onClose, onCreated }) {
  const [startDate, setStartDate] = useState("");
  const [termMonths, setTermMonths] = useState("12");
  const [autoRenew, setAutoRenew] = useState(false);
  const [error, setError] = useState("");
  const submit = async (e) => {
    e.preventDefault(); setError("");
    try { onCreated(await contractFromQuote(quote.id, { startDate, termMonths: Number(termMonths), autoRenew })); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't create the contract.")); }
  };
  return (
    <form className="crm-convert" aria-label="Create contract" onSubmit={submit}>
      <label className="crm-field"><span>Start date</span><input type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} required /></label>
      <label className="crm-field"><span>Term (months)</span><input type="number" min="1" max="120" value={termMonths} onChange={(e) => setTermMonths(e.target.value)} required /></label>
      <label><input type="checkbox" checked={autoRenew} onChange={(e) => setAutoRenew(e.target.checked)} /> Renews automatically</label>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions"><button type="submit" className="btn-primary">Create contract</button><button type="button" className="btn-secondary" onClick={onClose}>Cancel</button></div>
    </form>
  );
}

function EmailQuote({ quote, onSent }) {
  const [open, setOpen] = useState(false);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const send = async () => {
    setBusy(true); setError("");
    try { onSent(await emailQuote(quote.id, message.trim() || undefined)); setOpen(false); }
    catch (e) { setError(apiErrorMessage(e, "The e-mail wasn't sent.")); } finally { setBusy(false); }
  };
  if (!open) return <button type="button" className="btn-primary" onClick={() => setOpen(true)}>Send by e-mail</button>;
  return (
    <div className="crm-convert" aria-label="Send quote by e-mail">
      <p className="crm-muted">Goes to the quote's contact. The quote is marked as sent only if the e-mail goes out.</p>
      <label className="crm-field"><span>Message (optional)</span><textarea rows={3} value={message} onChange={(e) => setMessage(e.target.value)} /></label>
      {error && <p role="alert" className="crm-error">{error} The quote is unchanged.</p>}
      <div className="crm-actions"><button type="button" className="btn-primary" disabled={busy} onClick={send}>{busy ? "Sending…" : "Send"}</button><button type="button" className="btn-secondary" onClick={() => setOpen(false)}>Cancel</button></div>
    </div>
  );
}

function AcceptanceLinks({ quoteId, onDecided }) {
  const [links, setLinks] = useState([]);
  const [fresh, setFresh] = useState(null);
  const [error, setError] = useState("");
  const load = useCallback(() => getAcceptanceLinks(quoteId).then((l) => { setLinks(l); if (l.some((x) => x.status === "SIGNED" || x.status === "DECLINED")) onDecided(); }).catch(() => setLinks([])), [quoteId, onDecided]);
  useEffect(() => { load(); }, [load]);
  const make = async () => {
    setError("");
    try { const r = await createAcceptanceLink(quoteId); setFresh(`${window.location.origin}${r.path}`); await load(); }
    catch (e) { setError(apiErrorMessage(e, "Couldn't create the link.")); }
  };
  const cancel = async (id) => { setError(""); try { await cancelAcceptanceLink(quoteId, id); setFresh(null); await load(); } catch (e) { setError(apiErrorMessage(e, "Couldn't cancel the link.")); } };
  return (
    <section className="crm-panel" aria-label="Customer acceptance link">
      <h3>Customer acceptance link</h3>
      <p className="crm-muted">Gives the customer a private page where they can accept or decline without an account. They type their name and tick a box; Prowosma records the time, network address and a fingerprint of the quote. This is a simple acceptance, not a certified e-signature. A new link cancels the old one, and the link stops working if the quote changes.</p>
      <button type="button" className="btn-secondary" onClick={make}>Create a link</button>
      {fresh && <p role="status">Copy this link now; it won't be shown again: <input readOnly aria-label="Acceptance link" value={fresh} onFocus={(e) => e.target.select()} /></p>}
      {error && <p role="alert" className="crm-error">{error}</p>}
      <ul>{links.map((l) => (
        <li key={l.id}>{l.status.toLowerCase()} · made by {l.requestedBy}{l.status === "PENDING" ? `, valid until ${String(l.expiresAt).slice(0, 10)}` : ""}{l.signerName ? ` · ${l.signerName}` : ""}{l.declineReason ? ` · reason: ${l.declineReason}` : ""}{" "}
          {l.status === "PENDING" && <button type="button" className="btn-secondary" onClick={() => cancel(l.id)}>Cancel link</button>}</li>))}</ul>
    </section>
  );
}
