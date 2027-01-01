import { useState } from "react";
import { shopForgot, shopLogin, shopLogout, shopMyOrders, shopRegister, shopReset } from "../api/ops";

const msg = (e) => e?.response?.data?.message || "That didn't work. Please try again.";

/**
 * Customer account for one shop: sign up, sign in, order history, forgotten password. The session lives only in memory (it ends when the page closes).
 * E-mail isn't verified at sign-up; the reset link sent to the address is the proof of ownership.
 */
export default function ShopAccount({ slug = "", session = null, setSession = () => {}, btn = {}, resetToken = "" }) {
  const [mode, setMode] = useState(resetToken ? "reset" : "login");
  const [f, setF] = useState({ name: "", email: "", password: "" });
  const [note, setNote] = useState("");
  const [error, setError] = useState("");
  const [orders, setOrders] = useState(null);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const run = async (fn) => { setError(""); setNote(""); try { return await fn(); } catch (e) { setError(msg(e)); return null; } };
  if (session?.session) {
    return (
      <section aria-label="Your account">
        <h2>Hello {session.name || session.email}</h2>
        <p>{session.email}</p>
        <button style={btn} type="button" onClick={async () => { const r = await run(() => shopMyOrders(slug, session.session)); if (Array.isArray(r)) setOrders(r); }}>My orders</button>{" "}
        <button type="button" onClick={async () => { await run(() => shopLogout(slug, session.session)); setSession(null); setOrders(null); }}>Sign out</button>
        {error && <p role="alert">{error}</p>}
        {Array.isArray(orders) && (orders.length === 0 ? <p>No orders yet on this account.</p> : <ul>{orders.map((o) => <li key={o.number}>{o.number}: {String(o.status).toLowerCase()}, {o.total} {o.currency}</li>)}</ul>)}
      </section>
    );
  }
  return (
    <section aria-label="Account">
      <h2>{{ login: "Sign in", register: "Create an account", forgot: "Forgotten password", reset: "Choose a new password" }[mode]}</h2>
      <form onSubmit={async (e) => {
        e.preventDefault();
        if (mode === "login" || mode === "register") { const r = await run(() => (mode === "login" ? shopLogin(slug, { email: f.email, password: f.password }) : shopRegister(slug, f))); if (r?.session) setSession(r); }
        else if (mode === "forgot") { const r = await run(() => shopForgot(slug, f.email)); if (r) setNote("If that address has an account, a reset link is on its way."); }
        else { const r = await run(() => shopReset(slug, resetToken, f.password)); if (r) { setNote("Password changed. Please sign in."); setMode("login"); } }
      }}>
        {mode === "register" && <label>Name <input required value={f.name} onChange={set("name")} /></label>}
        {mode !== "reset" && <label>Email <input required type="email" value={f.email} onChange={set("email")} /></label>}
        {mode !== "forgot" && <label>Password (at least 10 characters) <input required type="password" autoComplete={mode === "login" ? "current-password" : "new-password"} value={f.password} onChange={set("password")} /></label>}
        <button style={btn} type="submit">{{ login: "Sign in", register: "Create account", forgot: "Send reset link", reset: "Change password" }[mode]}</button>
      </form>
      {error && <p role="alert">{error}</p>}
      {note && <p role="status">{note}</p>}
      <p>
        {mode !== "login" && <button type="button" onClick={() => setMode("login")}>Sign in</button>}{" "}
        {mode !== "register" && <button type="button" onClick={() => setMode("register")}>New here? Create an account</button>}{" "}
        {mode === "login" && <button type="button" onClick={() => setMode("forgot")}>Forgot password</button>}
      </p>
    </section>
  );
}
