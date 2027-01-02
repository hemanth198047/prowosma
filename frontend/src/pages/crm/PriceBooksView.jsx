import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { createPriceBook, listRecords, getPriceBooks, updatePriceBook } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";
import QuoteApprovalSettings from "./QuoteApprovalSettings";
import CompanyDefaultsPanel from "./CompanyDefaultsPanel";

/** Price books: named price lists that override the product list price for the products they contain. */
export default function PriceBooksView() {
  const { can } = useOutletContext();
  const [books, setBooks] = useState(null);
  const [products, setProducts] = useState([]);
  const [error, setError] = useState("");
  const [editing, setEditing] = useState(null);   // null | "new" | book
  const load = useCallback(() => getPriceBooks().then((b) => { setBooks(b); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't load price books."))), []);
  useEffect(() => { load(); listRecords("products", { size: 100 }).then((r) => setProducts(r.items)).catch(() => setProducts([])); }, [load]);
  const manage = can("PRODUCT", "CREATE") && can("PRODUCT", "UPDATE");
  if (error) return <p role="alert" className="crm-error">{error}</p>;
  if (!books) return <p role="status">Loading…</p>;
  return (
    <div aria-label="Price books">
      <h2>Price books</h2>
      <p className="crm-muted">A price book is a list of special prices, for a partner, region or customer group. Pick one on a quote and its prices replace the normal product price for the products it lists; every other product keeps its list price. Prices already on a quote line are never changed.</p>
      {manage && !editing && <button type="button" className="btn-primary" onClick={() => setEditing("new")}>New price book</button>}
      {editing && <Editor book={editing === "new" ? null : editing} products={products} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); load(); }} />}
      {books.length === 0 ? <p className="crm-muted">No price books yet.</p> : (
        <table className="crm-table" aria-label="Price book list">
          <thead><tr><th scope="col">Name</th><th scope="col">Currency</th><th scope="col">Products</th><th scope="col">Status</th><th scope="col"></th></tr></thead>
          <tbody>{books.map((b) => (
            <tr key={b.id}><td>{b.name}</td><td>{b.currency}</td><td>{b.entries.length}</td><td>{b.active ? "Active" : "Switched off"}</td>
              <td>{manage && <button type="button" className="btn-secondary" aria-label={`Edit ${b.name}`} onClick={() => setEditing(b)}>Edit</button>}</td></tr>))}</tbody>
        </table>
      )}
      <QuoteApprovalSettings canConfigure={can("SETTINGS", "CONFIGURE")} />
      <CompanyDefaultsPanel canConfigure={can("SETTINGS", "CONFIGURE")} />
    </div>
  );
}

function Editor({ book, products, onClose, onSaved }) {
  const [name, setName] = useState(book?.name || "");
  const [currency, setCurrency] = useState(book?.currency || "INR");
  const [active, setActive] = useState(book ? book.active : true);
  const [entries, setEntries] = useState((book?.entries || []).map((e) => ({ productId: e.productId, unitPrice: String(e.unitPrice) })));
  const [error, setError] = useState("");
  const usable = products.filter((p) => (p.currency || "INR") === currency);
  const nameOf = (id) => products.find((p) => p.id === id)?.name || id;
  const set = (i, k, v) => setEntries(entries.map((e, j) => (j === i ? { ...e, [k]: v } : e)));
  const submit = async (e) => {
    e.preventDefault(); setError("");
    const body = { name: name.trim(), currency, active, entries: entries.map((x) => ({ productId: x.productId, unitPrice: Number(x.unitPrice) })) };
    try { book ? await updatePriceBook(book.id, { ...body, version: book.version }) : await createPriceBook(body); onSaved(); }
    catch (err) { setError(apiErrorMessage(err, "Couldn't save the price book.")); }
  };
  return (
    <form className="crm-convert" aria-label="Price book editor" onSubmit={submit}>
      <label className="crm-field"><span>Name</span><input value={name} onChange={(e) => setName(e.target.value)} required /></label>
      <label className="crm-field"><span>Currency</span><input value={currency} onChange={(e) => setCurrency(e.target.value.toUpperCase())} disabled={!!book && book.entries.length > 0} /></label>
      <label><input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} /> Active</label>
      {entries.map((en, i) => (
        <div key={i} className="crm-line">
          <select aria-label={`Product ${i + 1}`} value={en.productId} onChange={(e) => set(i, "productId", e.target.value)} required>
            <option value="">Choose a product</option>
            {(en.productId && !usable.some((p) => p.id === en.productId) ? [{ id: en.productId, name: nameOf(en.productId) }] : []).concat(usable).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
          <input aria-label={`Price ${i + 1}`} type="number" min="0" step="any" value={en.unitPrice} onChange={(e) => set(i, "unitPrice", e.target.value)} required />
          {en.productId && products.find((p) => p.id === en.productId) && <span className="crm-muted">list {money(products.find((p) => p.id === en.productId).unitPrice, currency)}</span>}
          <button type="button" className="btn-secondary" aria-label={`Remove product ${i + 1}`} onClick={() => setEntries(entries.filter((_, j) => j !== i))}>Remove</button>
        </div>
      ))}
      <button type="button" className="btn-secondary" onClick={() => setEntries([...entries, { productId: "", unitPrice: "" }])}>Add product</button>
      {usable.length === 0 && <p className="crm-muted">No products are priced in {currency}.</p>}
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions"><button type="submit" className="btn-primary">Save price book</button><button type="button" className="btn-secondary" onClick={onClose}>Cancel</button></div>
    </form>
  );
}
