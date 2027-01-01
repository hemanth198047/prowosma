import { useCallback, useEffect, useRef, useState } from "react";
import { useParams } from "react-router-dom";
import axios from "axios";

const base = (import.meta.env.VITE_API_URL || "http://localhost:9090") + "/api/public/crm/portal/";
const errText = (e, fallback) => e?.response?.data?.message || fallback;
const KEY = "supportPortalToken";
const store = { get: () => { try { return sessionStorage.getItem(KEY) || ""; } catch { return ""; } }, set: (v) => { try { v ? sessionStorage.setItem(KEY, v) : sessionStorage.removeItem(KEY); } catch { /* private mode */ } } };

/** The customer's own support portal. It talks to /api/public/crm/portal with its own session token and never uses the staff login. */
export default function SupportPortalPage() {
  const { key } = useParams();
  const invite = new URLSearchParams(window.location.search).get("invite") || "";
  const reset = new URLSearchParams(window.location.search).get("reset") || "";
  const [forgot, setForgot] = useState(false);
  const [token, setToken] = useState(store.get());
  const [me, setMe] = useState(null);
  const [msg, setMsg] = useState("");
  const [f, setF] = useState({ email: "", password: "" });
  const [tab, setTab] = useState("requests");
  const [tickets, setTickets] = useState([]);
  const [open, setOpen] = useState(null);
  const [reply, setReply] = useState("");
  const [nt, setNt] = useState({ subject: "", description: "", priority: "MEDIUM" });
  const [catalog, setCatalog] = useState([]);
  const [pick, setPick] = useState(null);
  const [answers, setAnswers] = useState({});
  const [q, setQ] = useState("");
  const [articles, setArticles] = useState([]);
  const [chat, setChat] = useState(null);
  const [say, setSay] = useState("");
  const [botOptIn, setBotOptIn] = useState(false);
  const timer = useRef(null);

  const call = useCallback((method, path, data, params) => axios({ method, url: base + key + path, data, params, headers: token ? { "X-Portal-Token": token } : {} }).then((r) => r.data), [key, token]);
  const signedOut = (e) => { if (e?.response?.status === 401 && token) { store.set(""); setToken(""); setMe(null); setMsg("Please sign in again."); return true; } return false; };
  const fail = (e, fb) => { if (!signedOut(e)) setMsg(errText(e, fb)); };

  useEffect(() => { if (token) call("get", "/me").then(setMe).catch((e) => fail(e, "Couldn't open the portal.")); /* eslint-disable-next-line */ }, [token]);
  const loadTickets = useCallback(() => call("get", "/tickets").then(setTickets).catch((e) => fail(e, "Couldn't load your requests.")), [call]); // eslint-disable-line
  useEffect(() => { if (me) { loadTickets(); call("get", "/catalog").then(setCatalog).catch(() => {}); } }, [me]); // eslint-disable-line
  useEffect(() => { if (me && tab === "help") call("get", "/articles", null, { q: q || undefined }).then(setArticles).catch(() => {}); }, [me, tab, q]); // eslint-disable-line

  // the chat is read again every few seconds while it is open
  useEffect(() => {
    clearInterval(timer.current);
    if (chat && chat.status !== "CLOSED") timer.current = setInterval(() => call("get", `/chat/${chat.id}`).then(setChat).catch(() => {}), 4000);
    return () => clearInterval(timer.current);
  }, [chat?.id, chat?.status]); // eslint-disable-line

  const enter = (r) => { store.set(r.token); setToken(r.token); setMsg(""); };
  const login = async (e) => { e.preventDefault(); setMsg(""); try { enter(await call("post", "/login", f)); } catch (x) { setMsg(errText(x, "Couldn't sign in.")); } };
  const activate = async (e) => { e.preventDefault(); setMsg(""); try { enter(await call("post", "/activate", { invite, password: f.password })); } catch (x) { setMsg(errText(x, "Couldn't set the password.")); } };
  const sendLink = async (e) => { e.preventDefault(); setMsg(""); try { const r = await call("post", "/forgot", { email: f.email }); setMsg(r.message || "If that address has a login, a reset link is on its way."); } catch (x) { setMsg(errText(x, "Couldn't send the link.")); } };
  const doReset = async (e) => { e.preventDefault(); setMsg(""); try { enter(await call("post", "/reset", { token: reset, password: f.password })); } catch (x) { setMsg(errText(x, "Couldn't reset the password.")); } };
  const logout = async () => { try { await call("post", "/logout"); } catch { /* already gone */ } store.set(""); setToken(""); setMe(null); setChat(null); };

  const shell = (c) => <main style={{ maxWidth: 820, margin: "2rem auto", padding: "0 1rem" }}><h1>Support portal</h1>{msg && <p role="alert">{msg}</p>}{c}</main>;

  if (!token || !me) {
    if (token && !msg) return shell(<p role="status">Loading…</p>);
    if (reset) return shell(<form onSubmit={doReset}><h2>Choose a new password</h2><p>Use at least 10 characters.</p>
      <label>New password<input type="password" autoComplete="new-password" value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></label>
      <button className="btn-primary" type="submit">Set password and sign in</button></form>);
    if (forgot && !invite) return shell(<form onSubmit={sendLink}><h2>Forgot your password?</h2><p>Enter your e-mail and we'll send a link to choose a new one.</p>
      <label>E-mail<input type="email" autoComplete="username" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></label>
      <button className="btn-primary" type="submit">Send link</button> <button type="button" className="btn-secondary" onClick={() => setForgot(false)}>Back to sign in</button></form>);
    return shell(invite
      ? <form onSubmit={activate}><h2>Choose your password</h2><p>Use at least 10 characters.</p>
          <label>Password<input type="password" autoComplete="new-password" value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></label>
          <button className="btn-primary" type="submit">Set password and sign in</button></form>
      : <form onSubmit={login}><h2>Sign in</h2>
          <label>E-mail<input type="email" autoComplete="username" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></label>
          <label>Password<input type="password" autoComplete="current-password" value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></label>
          <button className="btn-primary" type="submit">Sign in</button>
          <p><button type="button" className="btn-secondary" onClick={() => setForgot(true)}>Forgot your password?</button></p>
          <p>No login yet? Ask your support contact to invite you.</p></form>);
  }

  const view = async (id) => { try { setOpen(await call("get", `/tickets/${id}`)); setMsg(""); } catch (e) { fail(e, "Couldn't open that request."); } };
  const send = async (e) => { e.preventDefault(); try { setOpen(await call("post", `/tickets/${open.id}/reply`, { body: reply })); setReply(""); loadTickets(); } catch (x) { fail(x, "Couldn't send that."); } };
  const raise = async (e) => { e.preventDefault(); try { const t = await call("post", "/tickets", nt); setNt({ subject: "", description: "", priority: "MEDIUM" }); setMsg(`Request ${t.number} sent.`); loadTickets(); setTab("requests"); setOpen(t); } catch (x) { fail(x, "Couldn't send the request."); } };
  const order = async (e) => { e.preventDefault(); try { const t = await call("post", `/catalog/${pick.id}/request`, { answers }); setMsg(`Request ${t.number} sent.`); setPick(null); setAnswers({}); loadTickets(); setTab("requests"); } catch (x) { fail(x, "Couldn't send the request."); } };
  const startChat = async () => { try { setChat(await call("post", "/chat", { botOptIn })); setMsg(""); } catch (x) { fail(x, "Chat isn't available right now."); } };
  const talk = async (e) => { e.preventDefault(); if (!say.trim()) return; try { setChat(await call("post", `/chat/${chat.id}/messages`, { body: say })); setSay(""); } catch (x) { fail(x, "Couldn't send that."); } };

  return shell(<>
    <p>Signed in as {me.email} <button type="button" className="btn-secondary" onClick={logout}>Sign out</button></p>
    <div role="tablist">{[["requests", "My requests"], ["new", "New request"], ["services", "Services"], ["help", "Help articles"], ...(me.chatEnabled ? [["chat", "Chat"]] : [])].map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn-primary" : "btn-secondary"} onClick={() => setTab(k)}>{l}</button>)}</div>

    {tab === "requests" && (open
      ? <section><button type="button" className="btn-secondary" onClick={() => setOpen(null)}>Back</button>
          <h2>{open.number}: {open.subject}</h2><p>Status: <strong>{open.status.replace("_", " ")}</strong></p><p>{open.description}</p>
          {open.resolution && <p>Resolution: {open.resolution}</p>}
          {open.comments.map((c) => <p key={c.id}><strong>{c.from === "YOU" ? "You" : c.from === "COLLEAGUE" ? "A colleague" : "Support"}:</strong> {c.body}</p>)}
          {open.status !== "CLOSED" && <form onSubmit={send}><label>Add a message<textarea value={reply} onChange={(e) => setReply(e.target.value)} /></label><button className="btn-primary" type="submit" disabled={!reply.trim()}>Send</button></form>}</section>
      : <section>{tickets.length === 0 ? <p>You have no requests yet.</p> : <ul>{tickets.map((t) => <li key={t.id}><button type="button" className="link" onClick={() => view(t.id)}>{t.number}: {t.subject}</button> — {t.status.replace("_", " ")}</li>)}</ul>}</section>)}

    {tab === "new" && <form onSubmit={raise}><label>Subject<input value={nt.subject} onChange={(e) => setNt({ ...nt, subject: e.target.value })} /></label>
      <label>What is happening?<textarea value={nt.description} onChange={(e) => setNt({ ...nt, description: e.target.value })} /></label>
      <label>How urgent is it?<select value={nt.priority} onChange={(e) => setNt({ ...nt, priority: e.target.value })}><option value="LOW">Low</option><option value="MEDIUM">Medium</option><option value="HIGH">High</option></select></label>
      <button className="btn-primary" type="submit" disabled={!nt.subject.trim() || !nt.description.trim()}>Send request</button></form>}

    {tab === "services" && (pick
      ? <form onSubmit={order}><h2>{pick.name}</h2><p>{pick.description}</p>
          {pick.fields.map((fl) => <label key={fl.key}>{fl.label}{fl.required ? " *" : ""}
            {fl.type === "CHOICE" ? <select value={answers[fl.key] || ""} onChange={(e) => setAnswers({ ...answers, [fl.key]: e.target.value })}><option value="">Choose…</option>{fl.options.map((o) => <option key={o}>{o}</option>)}</select>
              : <input type={fl.type === "NUMBER" ? "number" : "text"} value={answers[fl.key] || ""} onChange={(e) => setAnswers({ ...answers, [fl.key]: e.target.value })} />}</label>)}
          <button className="btn-primary" type="submit">Request this</button> <button type="button" className="btn-secondary" onClick={() => setPick(null)}>Cancel</button></form>
      : <section>{catalog.length === 0 ? <p>No services are listed yet.</p> : <ul>{catalog.map((i) => <li key={i.id}><strong>{i.name}</strong> {i.description} <button type="button" className="btn-secondary" onClick={() => { setPick(i); setAnswers({}); }}>Request</button></li>)}</ul>}</section>)}

    {tab === "help" && <section><label>Search<input value={q} onChange={(e) => setQ(e.target.value)} /></label>
      {articles.length === 0 ? <p>No articles found.</p> : articles.map((a) => <article key={a.id}><h3>{a.title}</h3><p style={{ whiteSpace: "pre-wrap" }}>{a.body}</p></article>)}</section>}

    {tab === "chat" && (!chat
      ? <section><p>Chat with our team.</p>
          {me.chatbotEnabled && <label><input type="checkbox" checked={botOptIn} onChange={(e) => setBotOptIn(e.target.checked)} /> Start with the automated helper (answers from our help articles; you can ask for a person at any time)</label>}
          <button className="btn-primary" type="button" onClick={startChat}>Start chat</button></section>
      : <section aria-live="polite">{chat.messages.map((m) => <p key={m.n}><strong>{m.from === "VISITOR" ? "You" : m.author}:</strong> <span style={{ whiteSpace: "pre-wrap" }}>{m.body}</span></p>)}
          {chat.status === "CLOSED" ? <p>This chat has ended. <button type="button" className="btn-secondary" onClick={() => setChat(null)}>New chat</button></p>
            : <><form onSubmit={talk}><input aria-label="Message" value={say} onChange={(e) => setSay(e.target.value)} /><button className="btn-primary" type="submit">Send</button></form>
              {chat.status === "BOT" && <button type="button" className="btn-secondary" onClick={async () => setChat(await call("post", `/chat/${chat.id}/agent`))}>Talk to a person</button>}
              {chat.status === "WAITING" && <p>Waiting for an agent…</p>}
              <button type="button" className="btn-secondary" onClick={async () => setChat(await call("post", `/chat/${chat.id}/close`))}>End chat</button></>}</section>)}
  </>);
}
