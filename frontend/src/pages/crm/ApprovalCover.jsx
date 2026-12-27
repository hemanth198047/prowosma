import { useEffect, useState } from "react";
import { clearApprovalCover, getApprovalCover, setApprovalCover } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** "I'm away": hand your approvals to a workspace member for up to 90 days. They decide as themselves and the decision says they covered for you. */
export default function ApprovalCover() {
  const [cover, setCover] = useState(null);
  const [f, setF] = useState({ coverEmail: "", from: "", to: "" });
  const [error, setError] = useState("");
  const load = () => getApprovalCover().then(setCover).catch((e) => setError(apiErrorMessage(e, "Couldn't load your cover.")));
  useEffect(() => { load(); }, []);
  const save = async (e) => { e.preventDefault(); setError(""); try { setCover(await setApprovalCover({ coverEmail: f.coverEmail.trim(), from: f.from, to: f.to })); } catch (x) { setError(apiErrorMessage(x, "Cover wasn't saved.")); } };
  const clear = async () => { setError(""); try { await clearApprovalCover(); setCover({ coverEmail: null }); } catch (x) { setError(apiErrorMessage(x, "Cover wasn't removed.")); } };
  if (!cover && !error) return null;
  return (
    <form aria-label="Cover while away" onSubmit={save} style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "end", margin: "0.5rem 0" }}>
      <strong>When I'm away</strong>
      {cover?.coverEmail ? <span>{cover.coverEmail} decides for me from {cover.from} to {cover.to} <button type="button" className="btn-secondary" onClick={clear}>Stop cover</button></span> : <span className="crm-muted">Nobody decides for me.</span>}
      <input aria-label="Cover e-mail" placeholder="Colleague's e-mail" value={f.coverEmail} onChange={(e) => setF({ ...f, coverEmail: e.target.value })} required />
      <input aria-label="Cover from" type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} required />
      <input aria-label="Cover to" type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} required />
      <button type="submit" className="btn-secondary">Set cover</button>
      {error && <span role="alert" className="crm-error">{error}</span>}
    </form>
  );
}
