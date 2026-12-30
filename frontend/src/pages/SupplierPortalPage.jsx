import { useCallback, useEffect, useState } from "react";
import axios from "axios";

const base = (import.meta.env.VITE_API_URL || "http://localhost:9090") + "/api/public/supplier-portal";
const errText = (e, fallback) => e?.response?.data?.message || fallback;
const KEY = "supplierPortalToken";
const store = { get: () => { try { return sessionStorage.getItem(KEY) || ""; } catch { return ""; } }, set: (v) => { try { v ? sessionStorage.setItem(KEY, v) : sessionStorage.removeItem(KEY); } catch { /* private mode: the session lasts until reload */ } } };

/** The supplier's own page. It talks to /api/public/supplier-portal with its own token and never uses the staff login. */
export default function SupplierPortalPage() {
  const params = new URLSearchParams(window.location.search);
  const [org] = useState(params.get("org") || "");
  const [invite] = useState(params.get("invite") || "");
  const [token, setToken] = useState(store.get());
  const [msg, setMsg] = useState("");
  const [f, setF] = useState({ email: "", password: "", code: "" });
  const [data, setData] = useState(null);
  const [mfa, setMfa] = useState(null);
  const [code, setCode] = useState("");
  const [prices, setPrices] = useState({});
  const [quoteFor, setQuoteFor] = useState({ currency: "INR", validUntil: "", leadDays: "" });
  const api = useCallback((method, path, body) => axios({ method, url: base + path, data: body, headers: token ? { "X-Supplier-Token": token } : {} }).then((r) => r.data), [token]);
  const load = useCallback(async () => {
    try {
      const me = await api("get", "/me");
      if (me.mfaSetupRequired) { setData({ me, rfqs: [], orders: [] }); return; }
      const [rfqs, orders] = await Promise.all([api("get", "/rfqs"), api("get", "/orders")]);
      setData({ me, rfqs, orders });
    } catch (e) { if (e?.response?.status === 401) { store.set(""); setToken(""); } else setMsg(errText(e, "Couldn't load.")); }
  }, [api]);
  useEffect(() => { if (token) load(); }, [token, load]);
  const run = async (fn, ok) => { setMsg(""); try { await fn(); if (ok) setMsg(ok); return true; } catch (e) { setMsg(errText(e, "That didn't work.")); return false; } };

  if (invite && !token) return <main className="crm-page" aria-label="Supplier portal"><h1>Supplier portal</h1>
    <form className="crm-panel" aria-label="Choose a password" onSubmit={(e) => { e.preventDefault(); run(async () => { await api("post", "/accept", { org, invite, password: f.password }); window.history.replaceState(null, "", "/supplier-portal?org=" + encodeURIComponent(org)); window.location.reload(); }); }}>
      <p>Welcome. Choose a password (at least 12 characters, with letters and numbers) to activate your access.</p>
      <label>Password<input type="password" autoComplete="new-password" required minLength={12} value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></label>
      <button className="btn" type="submit">Activate</button>{msg && <p role="alert">{msg}</p>}
    </form></main>;
  if (!token) return <main className="crm-page" aria-label="Supplier portal"><h1>Supplier portal</h1>
    <form className="crm-panel" aria-label="Sign in" onSubmit={(e) => { e.preventDefault(); run(async () => { const r = await api("post", "/login", { org, email: f.email, password: f.password, code: f.code }); store.set(r.token); setToken(r.token); setF({ email: "", password: "", code: "" }); }); }}>
      <label>E-mail<input type="email" autoComplete="username" required value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></label>
      <label>Password<input type="password" autoComplete="current-password" required value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></label>
      <label>Authenticator code (if you set one up)<input inputMode="numeric" autoComplete="one-time-code" maxLength={8} value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} /></label>
      <button className="btn" type="submit">Sign in</button>{msg && <p role="alert">{msg}</p>}
    </form></main>;
  if (!data) return <main className="crm-page" role="status">{msg || "Loading…"}</main>;
  return <main className="crm-page" aria-label="Supplier portal">
    <h1>{data.me.supplier}</h1>
    <p>Signed in as {data.me.email} · <button className="btn btn-secondary" type="button" onClick={async () => { await run(() => api("post", "/logout")); store.set(""); setToken(""); setData(null); }}>Sign out</button></p>
    {msg && <p role="status">{msg}</p>}
    {(data.me.mfaSetupRequired || !data.me.totpEnabled) && <section aria-label="Authenticator">
      <h2>{data.me.mfaSetupRequired ? "Set up your authenticator to continue" : "Add an authenticator code to your sign-in"}</h2>
      {!mfa ? <button className="btn" type="button" onClick={() => run(async () => setMfa(await api("post", "/mfa/setup")))}>Start</button> : <form aria-label="Confirm authenticator" onSubmit={(e) => { e.preventDefault(); run(async () => { await api("post", "/mfa/enable", { code }); setMfa(null); setCode(""); await load(); }, "Authenticator is on."); }}>
        <p>Add this key to an authenticator app, then enter the 6-digit code: <code>{mfa.secret}</code></p>
        <label>Code<input inputMode="numeric" required maxLength={8} value={code} onChange={(e) => setCode(e.target.value)} /></label><button className="btn" type="submit">Turn on</button></form>}
    </section>}
    {!data.me.mfaSetupRequired && <>
      <section aria-label="Requests for quotation"><h2>Requests for quotation</h2>
        {data.rfqs.length === 0 ? <p className="muted">Nothing waiting for a quote.</p> : data.rfqs.map((r) => <div key={r.id} className="crm-panel"><strong>{r.number}</strong> · {r.title} · {r.status}{r.closesOn ? ` · closes ${r.closesOn}` : ""}
          <ul>{r.lines.map((l) => <li key={l.itemId}>{l.name} ({l.sku}) × {l.quantity}{r.myQuote ? ` — your price ${r.myQuote.lines.find((x) => x.itemId === l.itemId)?.unitPrice ?? "—"}` : ""}</li>)}</ul>
          {r.status === "OPEN" && <form aria-label={`Quote for ${r.number}`} onSubmit={(e) => { e.preventDefault(); run(async () => { await api("post", `/rfqs/${r.id}/quote`, { ...quoteFor, lines: r.lines.map((l) => ({ itemId: l.itemId, unitPrice: prices[r.id + l.itemId] })) }); await load(); }, "Quote sent."); }}>
            {r.lines.map((l) => <label key={l.itemId}>Price for {l.name}<input required inputMode="decimal" value={prices[r.id + l.itemId] || ""} onChange={(e) => setPrices({ ...prices, [r.id + l.itemId]: e.target.value })} /></label>)}
            <label>Currency<input required maxLength={3} value={quoteFor.currency} onChange={(e) => setQuoteFor({ ...quoteFor, currency: e.target.value })} /></label>
            <label>Valid until<input required type="date" value={quoteFor.validUntil} onChange={(e) => setQuoteFor({ ...quoteFor, validUntil: e.target.value })} /></label>
            <label>Lead time (days)<input inputMode="numeric" value={quoteFor.leadDays} onChange={(e) => setQuoteFor({ ...quoteFor, leadDays: e.target.value })} /></label>
            <button className="btn" type="submit">{r.myQuote ? "Replace my quote" : "Send quote"}</button></form>}
        </div>)}
      </section>
      <section aria-label="Purchase orders"><h2>Purchase orders</h2>
        {data.orders.length === 0 ? <p className="muted">No orders yet.</p> : data.orders.map((o) => <div key={o.id} className="crm-panel"><strong>{o.number}</strong> · {o.status.replace("_", " ")} · {o.total} {o.currency}{o.expectedDate ? ` · expected ${o.expectedDate}` : ""}
          <ul>{o.lines.map((l) => <li key={l.itemId}>{l.name}: {l.quantity} at {l.unitPrice}, received {l.received}</li>)}</ul></div>)}
      </section></>}
  </main>;
}
