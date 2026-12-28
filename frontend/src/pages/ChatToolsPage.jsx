import { useCallback, useEffect, useState } from "react";
import client, { unwrapList } from "../api/client";
import { cancelScheduledMessage, createPoll, getChatStatuses, getSavedMessages, getScheduledMessages, getUnread, scheduleMessage, searchChat, setChatStatus, unsaveMessage } from "../api/ops";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const local = (iso) => new Date(iso).toLocaleString();

/** Saved messages, scheduled messages, polls, search, unread and your status. The channels themselves stay on the Channels page. */
export default function ChatToolsPage() {
  const { show } = useToast();
  const [tab, setTab] = useState("unread");
  const [channels, setChannels] = useState([]);
  const [data, setData] = useState({});
  const [off, setOff] = useState(false);
  const [sch, setSch] = useState({ channelId: "", content: "", when: "" });
  const [poll, setPoll] = useState({ channelId: "", question: "", options: "", multiple: false, anonymous: true });
  const [q, setQ] = useState({ q: "", channelId: "", from: "", after: "", before: "" });
  const [st, setSt] = useState({ state: "AVAILABLE", text: "" });
  const fail = (e, d) => { if (e?.response?.data?.code === "FEATURE_DISABLED") setOff(true); else show(apiErrorMessage(e, d || "That didn't work."), "error"); };
  const load = useCallback(async (t) => {
    try {
      const chs = unwrapList(await client.get("/channels")); setChannels(chs);
      if (t === "unread") { const u = await getUnread(); setData((d) => ({ ...d, unread: u && typeof u === "object" && !Array.isArray(u) ? Object.fromEntries(Object.entries(u).map(([k, v]) => [k, Number(v) || 0])) : {} })); }
      if (t === "saved") { const s = await getSavedMessages(); setData((d) => ({ ...d, saved: s })); }
      if (t === "scheduled") { const s = await getScheduledMessages(); setData((d) => ({ ...d, scheduled: s })); }
      if (t === "status") { const s = await getChatStatuses(); setData((d) => ({ ...d, statuses: s })); }
    } catch (e) { fail(e); }
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(tab); }, [tab, load]);
  const cname = (id) => channels.find((c) => c.id === id)?.name || "a channel";
  const chooser = (value, onChange) => <select required value={value} onChange={(e) => onChange(e.target.value)}><option value="">Choose…</option>{channels.filter((c) => !c.archived).map((c) => <option key={c.id} value={c.id}>{c.type === "DM" ? "Direct message" : `#${c.name}`}</option>)}</select>;

  if (off) return <div className="crm-page"><div className="empty-state"><h2>Chat tools aren't turned on</h2><p>An admin can turn them on under Admin Centre → Feature flags (chat).</p></div></div>;
  return (
    <div className="acc-page">
      <PageHeader title="Chat tools" description="Saved and scheduled messages, polls, search and your status. Calls, bots and guests aren't built yet." />
      <div role="tablist" aria-label="Chat tools">{[["unread", "Unread"], ["saved", "Saved"], ["scheduled", "Scheduled"], ["poll", "New poll"], ["search", "Search"], ["status", "Status"]].map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} type="button" className="btn" onClick={() => setTab(k)}>{l}</button>)}</div>

      {tab === "unread" && (data.unread == null ? <p role="status">Loading…</p> : Object.keys(data.unread).length === 0 ? <p className="muted">You're all caught up.</p> :
        <ul>{Object.entries(data.unread).map(([id, n]) => <li key={id}>{cname(id)}: {n} unread</li>)}</ul>)}

      {tab === "saved" && (!data.saved ? <p role="status">Loading…</p> : data.saved.length === 0 ? <p className="muted">Nothing saved. Use Save under a message in a channel.</p> :
        <ul>{data.saved.map((m) => <li key={m.id}><strong>{m.author}</strong> in {cname(m.channelId)}: {m.content} <button className="btn" type="button" onClick={async () => { try { await unsaveMessage(m.id); load("saved"); } catch (e) { fail(e); } }}>Remove</button></li>)}</ul>)}

      {tab === "scheduled" && <>
        <form className="crm-panel acc-form-grid" aria-label="Schedule a message" onSubmit={async (e) => { e.preventDefault(); try { await scheduleMessage(sch.channelId, sch.content, new Date(sch.when).toISOString()); show("Scheduled.", "success"); setSch({ ...sch, content: "" }); load("scheduled"); } catch (x) { fail(x); } }}>
          <label>Channel{chooser(sch.channelId, (v) => setSch({ ...sch, channelId: v }))}</label>
          <label>Message<input required maxLength={4000} value={sch.content} onChange={(e) => setSch({ ...sch, content: e.target.value })} /></label>
          <label>Send at<input required type="datetime-local" value={sch.when} onChange={(e) => setSch({ ...sch, when: e.target.value })} /></label>
          <button className="btn" type="submit">Schedule</button>
        </form>
        {data.scheduled && (data.scheduled.length === 0 ? <p className="muted">No scheduled messages.</p> : <ul>{data.scheduled.map((s) => <li key={s.id}>{local(s.sendAt)} to {cname(s.channelId)}: {s.content} {s.status === "FAILED" ? <em>({s.failure})</em> : null} <button className="btn" type="button" onClick={async () => { try { await cancelScheduledMessage(s.id); load("scheduled"); } catch (x) { fail(x); } }}>Cancel</button></li>)}</ul>)}
      </>}

      {tab === "poll" && <form className="crm-panel acc-form-grid" aria-label="New poll" onSubmit={async (e) => {
        e.preventDefault();
        try { await createPoll(poll.channelId, { question: poll.question, options: poll.options.split("\n").map((s) => s.trim()).filter(Boolean), multiple: poll.multiple, anonymous: poll.anonymous }); show("Poll posted in the channel.", "success"); setPoll({ ...poll, question: "", options: "" }); } catch (x) { fail(x); }
      }}>
        <label>Channel{chooser(poll.channelId, (v) => setPoll({ ...poll, channelId: v }))}</label>
        <label>Question<input required maxLength={300} value={poll.question} onChange={(e) => setPoll({ ...poll, question: e.target.value })} /></label>
        <label>Options, one per line (2 to 10)<textarea required rows={4} value={poll.options} onChange={(e) => setPoll({ ...poll, options: e.target.value })} /></label>
        <label><input type="checkbox" checked={poll.multiple} onChange={(e) => setPoll({ ...poll, multiple: e.target.checked })} /> Allow more than one choice</label>
        <label><input type="checkbox" checked={poll.anonymous} onChange={(e) => setPoll({ ...poll, anonymous: e.target.checked })} /> Anonymous (don't show who voted)</label>
        <button className="btn" type="submit">Post poll</button>
      </form>}

      {tab === "search" && <>
        <form className="crm-panel acc-form-grid" aria-label="Search messages" onSubmit={async (e) => { e.preventDefault(); try { const params = Object.fromEntries(Object.entries(q).filter(([, v]) => v)); setData({ ...data, found: await searchChat(params) }); } catch (x) { fail(x); } }}>
          <label>Words<input required minLength={2} maxLength={100} value={q.q} onChange={(e) => setQ({ ...q, q: e.target.value })} /></label>
          <label>Channel<select value={q.channelId} onChange={(e) => setQ({ ...q, channelId: e.target.value })}><option value="">Any</option>{channels.map((c) => <option key={c.id} value={c.id}>{c.type === "DM" ? "Direct message" : `#${c.name}`}</option>)}</select></label>
          <label>From (email)<input value={q.from} onChange={(e) => setQ({ ...q, from: e.target.value })} /></label>
          <label>After<input type="date" value={q.after} onChange={(e) => setQ({ ...q, after: e.target.value })} /></label>
          <label>Before<input type="date" value={q.before} onChange={(e) => setQ({ ...q, before: e.target.value })} /></label>
          <button className="btn" type="submit">Search</button>
        </form>
        {data.found && (data.found.length === 0 ? <p className="muted">No messages found.</p> : <ul>{data.found.map((m) => <li key={m.id}><strong>{m.author}</strong> in {cname(m.channelId)}, {local(m.createdAt)}: {m.content}</li>)}</ul>)}
      </>}

      {tab === "status" && <>
        <form className="crm-panel acc-form-grid" aria-label="My status" onSubmit={async (e) => { e.preventDefault(); try { await setChatStatus(st); show("Status saved.", "success"); load("status"); } catch (x) { fail(x); } }}>
          <label>State<select value={st.state} onChange={(e) => setSt({ ...st, state: e.target.value })}><option value="AVAILABLE">Available</option><option value="BUSY">Busy</option><option value="AWAY">Away</option><option value="DND">Do not disturb</option></select></label>
          <label>What others see<input maxLength={100} value={st.text} onChange={(e) => setSt({ ...st, text: e.target.value })} /></label>
          <button className="btn" type="submit">Save status</button>
        </form>
        <p className="muted">This is what people choose to show. It isn't live online presence.</p>
        {data.statuses && <ul>{data.statuses.map((s) => <li key={s.email}>{s.email}: {s.state.toLowerCase()}{s.text ? `, ${s.text}` : ""}</li>)}</ul>}
      </>}
    </div>
  );
}
