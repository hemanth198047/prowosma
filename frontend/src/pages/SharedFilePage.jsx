import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { downloadSharedFile, getSharedFile } from "../api/ops";
import { saveBlob } from "./crm/download";

async function blobMessage(e) {
  try { const t = await e?.response?.data?.text?.(); return JSON.parse(t).message; } catch { return null; }
}

/** What a person sees when they open a shared file link. No account needed. */
export default function SharedFilePage() {
  const { token } = useParams();
  const [info, setInfo] = useState(null);
  const [error, setError] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => { getSharedFile(token).then(setInfo).catch(() => setError("This link isn't available. It may have expired or been withdrawn.")); }, [token]);
  const shell = (c) => <main style={{ maxWidth: 520, margin: "3rem auto", padding: "0 1rem" }}>{c}</main>;
  if (error && !info) return shell(<><h1>Link not available</h1><p role="alert">{error}</p></>);
  if (!info) return shell(<p role="status">Loading…</p>);
  return shell(
    <form onSubmit={async (e) => {
      e.preventDefault(); setBusy(true); setError("");
      try { saveBlob(await downloadSharedFile(token, password), info.name); } catch (x) { setError((await blobMessage(x)) || "That didn't work."); } finally { setBusy(false); }
    }}>
      <h1>{info.name}</h1>
      <p>{Math.max(1, Math.round(info.size / 1024))} KB. Available until {new Date(info.expiresAt).toLocaleDateString()}.</p>
      {info.passwordRequired && <label>Password<input type="password" required autoComplete="off" value={password} onChange={(e) => setPassword(e.target.value)} /></label>}
      {error && <p role="alert">{error}</p>}
      <button className="btn" type="submit" disabled={busy}>Download</button>
    </form>
  );
}
