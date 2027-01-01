import { useEffect, useMemo, useState } from "react";
import { useParams } from "react-router-dom";
import ShopAccount from "../components/ShopAccount";
import ShopCardPay from "../components/ShopCardPay";
import { shopCheckout, shopPage, shopProducts, shopQuote, shopSaveCart, shopStore, shopTrack } from "../api/ops";

const THEMES = { LIGHT: { bg: "#ffffff", fg: "#0f172a" }, DARK: { bg: "#0f172a", fg: "#f8fafc" }, WARM: { bg: "#fff7ed", fg: "#431407" } };
const msg = (e) => e?.response?.data?.message || "That didn't work. Please try again.";

/** The public storefront at /shop/:slug. No account is needed: guests order and get a tracking code. */
export default function ShopPage() {
  const { slug } = useParams();
  const [store, setStore] = useState(null);
  const [err, setErr] = useState("");
  const [view, setView] = useState({ name: "home" });
  const [products, setProducts] = useState([]);
  const [q, setQ] = useState("");
  const [cart, setCart] = useState([]);
  const [session, setSession] = useState(null);
  useEffect(() => { shopStore(slug).then(setStore).catch(() => setErr("This shop isn't open.")); }, [slug]);
  useEffect(() => { if (store) shopProducts(slug, q).then(setProducts).catch(() => setProducts([])); }, [store, slug, q]);
  useEffect(() => { if (store) document.title = store.seoTitle || store.name; }, [store]);
  if (err) return <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }}><p role="alert">{err}</p></main>;
  if (!store) return <main style={{ padding: 16 }} role="status">Loading…</main>;
  const t = THEMES[store.theme] || THEMES.LIGHT, accent = store.primaryColor || "#4f46e5";
  const addToCart = (p, v) => setCart((c) => (c.find((l) => l.variantId === v.id) ? c.map((l) => (l.variantId === v.id ? { ...l, quantity: l.quantity + 1 } : l)) : [...c, { productId: p.id, variantId: v.id, title: p.title + (v.name ? ` - ${v.name}` : ""), quantity: 1 }]));
  const btn = { background: accent, color: "#fff", border: 0, padding: "8px 14px", borderRadius: 6, cursor: "pointer" };
  return (
    <div style={{ background: t.bg, color: t.fg, minHeight: "100vh" }}>
      <header style={{ display: "flex", gap: 16, alignItems: "center", padding: "12px 24px", borderBottom: `3px solid ${accent}`, flexWrap: "wrap" }}>
        <h1 style={{ margin: 0, cursor: "pointer" }} onClick={() => setView({ name: "home" })}>{store.name}</h1>
        <nav aria-label="Shop" style={{ display: "flex", gap: 12, flex: 1, flexWrap: "wrap" }}>{(store.pages || []).map((p) => <a key={p.slug} href="#page" style={{ color: accent }} onClick={(e) => { e.preventDefault(); setView({ name: "page", slug: p.slug }); }}>{p.title}</a>)}<a href="#track" style={{ color: accent }} onClick={(e) => { e.preventDefault(); setView({ name: "track" }); }}>Track an order</a></nav>
        <button type="button" onClick={() => setView({ name: "account" })}>{session ? "My account" : "Sign in"}</button>
        <button style={btn} type="button" onClick={() => setView({ name: "cart" })}>Basket ({cart.reduce((s, l) => s + l.quantity, 0)})</button>
      </header>
      <main style={{ maxWidth: 960, margin: "0 auto", padding: 24 }}>
        {view.name === "home" && <>
          <input aria-label="Search products" placeholder="Search" value={q} onChange={(e) => setQ(e.target.value)} />
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill,minmax(220px,1fr))", gap: 16, marginTop: 16 }}>
            {products.map((p) => <article key={p.id} style={{ border: "1px solid #cbd5e1", borderRadius: 8, padding: 12 }}><h2 style={{ fontSize: 18 }}>{p.title}</h2><p>{(p.description || "").slice(0, 120)}</p>
              {(p.variants || []).map((v) => <div key={v.id}>{v.name || v.sku}: <strong>{v.price}</strong> {store.currency} {v.inStock ? <button style={btn} type="button" onClick={() => addToCart(p, v)}>Add</button> : <em>Sold out</em>}</div>)}</article>)}
          </div>
          {products.length === 0 && <p>No products found.</p>}
        </>}
        {view.name === "page" && <PageView slug={slug} page={view.slug} accent={accent} />}
        {view.name === "cart" && <Cart slug={slug} store={store} cart={cart} setCart={setCart} session={session} btn={btn} onDone={(r) => setView({ name: "done", r })} />}
        {view.name === "done" && <div role="status"><h2>Thank you</h2><p>Your order <strong>{view.r.number}</strong> for {view.r.total} {view.r.currency} is placed. Pay by {String(view.r.paymentMethod).replace(/_/g, " ").toLowerCase()}.</p><p><strong>Tracking code: <code>{view.r.trackingCode}</code></strong><br />{view.r.message}</p>{String(view.r.paymentMethod) === "CARD" && store.cardPayments && <ShopCardPay slug={slug} order={view.r} email={view.r.email} btn={btn} />}</div>}
        {view.name === "account" && <ShopAccount slug={slug} session={session} setSession={setSession} btn={btn} resetToken={new URLSearchParams(window.location.search).get("reset") || ""} />}
        {view.name === "track" && <Track slug={slug} btn={btn} />}
      </main>
    </div>
  );
}

function PageView({ slug, page, accent }) {
  const [p, setP] = useState(null);
  useEffect(() => { shopPage(slug, page).then(setP).catch(() => setP(false)); }, [slug, page]);
  if (p === false) return <p>That page isn't available.</p>;
  if (!p) return <p role="status">Loading…</p>;
  return <article><h2>{p.title}</h2>{(p.blocks || []).map((b, i) => b.type === "HEADING" ? <h3 key={i}>{b.text}</h3> : b.type === "TEXT" ? <p key={i} style={{ whiteSpace: "pre-wrap" }}>{b.text}</p> : b.type === "BUTTON" ? <p key={i}><a href={b.link} style={{ color: accent }}>{b.text}</a></p> : b.type === "DIVIDER" ? <hr key={i} /> : null)}</article>;
}

function Cart({ slug, store, cart, setCart, session = null, btn, onDone }) {
  const [form, setForm] = useState({ name: "", email: "", phone: "", address: "", shipping: store.shipping[0]?.code || "", paymentMethod: store.paymentMethods[0] || "", coupon: "", marketingConsent: false, saveCart: false });
  const [quote, setQuote] = useState(null);
  const [error, setError] = useState("");
  const [hp, setHp] = useState("");
  const items = useMemo(() => cart.map((l) => ({ productId: l.productId, variantId: l.variantId, quantity: l.quantity })), [cart]);
  useEffect(() => { if (!items.length) { setQuote(null); return; } shopQuote(slug, { items, shipping: form.shipping, coupon: form.coupon || undefined }).then((q) => { setQuote(q); setError(""); }).catch((e) => { setError(msg(e)); setQuote(null); }); }, [slug, items, form.shipping, form.coupon]);
  if (!cart.length) return <p>Your basket is empty.</p>;
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.type === "checkbox" ? e.target.checked : e.target.value });
  return (
    <form onSubmit={async (e) => { e.preventDefault(); try { const r = await shopCheckout(slug, { ...form, items, website: hp, ...(session?.session ? { session: session.session } : {}) }); setCart([]); onDone({ ...r, email: form.email }); } catch (x) { setError(msg(x)); } }}>
      <h2>Your basket</h2>
      {cart.map((l) => <p key={l.variantId}>{l.title} × <input type="number" min="1" max="100" aria-label={`Quantity of ${l.title}`} style={{ width: 60 }} value={l.quantity} onChange={(e) => setCart(cart.map((x) => (x.variantId === l.variantId ? { ...x, quantity: Math.max(1, Number(e.target.value) || 1) } : x)))} /> <button type="button" onClick={() => setCart(cart.filter((x) => x.variantId !== l.variantId))}>Remove</button></p>)}
      <label>Coupon code <input value={form.coupon} onChange={set("coupon")} /></label>
      <label>Delivery <select value={form.shipping} onChange={set("shipping")}>{(store.shipping || []).map((s) => <option key={s.code} value={s.code}>{s.name} ({s.price})</option>)}</select></label>
      {quote && <p><strong>Items {quote.subtotal}, discount {quote.discount}, delivery {quote.shipping}, tax {quote.tax}. Total {quote.total} {store.currency}</strong> {quote.applied.length > 0 && `(${quote.applied.join(", ")})`}</p>}
      <label>Name <input required value={form.name} onChange={set("name")} /></label>
      <label>Email <input required type="email" value={form.email} onChange={set("email")} /></label>
      <label>Phone <input value={form.phone} onChange={set("phone")} /></label>
      <label>Delivery address <textarea required rows={3} value={form.address} onChange={set("address")} /></label>
      <label>Pay by <select required value={form.paymentMethod} onChange={set("paymentMethod")}>{(store.paymentMethods || []).map((m) => <option key={m} value={m}>{String(m).replace(/_/g, " ").toLowerCase()}</option>)}</select></label>
      <label><input type="checkbox" checked={form.marketingConsent} onChange={set("marketingConsent")} /> You may contact me about offers (optional)</label>
      <input aria-hidden="true" tabIndex={-1} autoComplete="off" name="website" value={hp} onChange={(e) => setHp(e.target.value)} style={{ position: "absolute", left: "-9999px" }} />
      {error && <p role="alert">{error}</p>}
      <button style={btn} type="submit" disabled={!quote}>Place order</button>{" "}
      <button type="button" onClick={async () => { if (!form.email) { setError("Enter your email first."); return; } if (!window.confirm("Keep this basket and let the shop contact you about it?")) return; try { await shopSaveCart(slug, { items, email: form.email, consent: true }); setError("Basket saved."); } catch (x) { setError(msg(x)); } }}>Save my basket and email me about it</button>
    </form>
  );
}

function Track({ slug, btn }) {
  const [f, setF] = useState({ number: "", email: "", code: "" });
  const [o, setO] = useState(null);
  const [err, setErr] = useState("");
  return (
    <form onSubmit={async (e) => { e.preventDefault(); try { setO(await shopTrack(slug, f)); setErr(""); } catch { setO(null); setErr("We couldn't find an order with those details."); } }}>
      <h2>Track an order</h2>
      {["number", "email", "code"].map((k) => <label key={k}>{{ number: "Order number", email: "Email", code: "Tracking code" }[k]} <input required value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} /></label>)}
      <button style={btn} type="submit">Look up</button>
      {err && <p role="alert">{err}</p>}
      {o && <p role="status">Order {o.number}: {o.status.toLowerCase()}, payment {o.paymentStatus.toLowerCase()}. Total {o.total} {o.currency}. {o.carrier && `Carrier ${o.carrier}.`} {o.trackingNumber && `Tracking ${o.trackingNumber}.`}</p>}
    </form>
  );
}
