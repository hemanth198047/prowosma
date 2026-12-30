import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import FormRunner from "../components/FormRunner";
import { frmDraft, frmFill, frmResume, frmSubmit, pubFormDraft, pubFormGet, pubFormResume, pubFormSubmit, pubFormChallenge, pubFormUpload } from "../api/ops";

/** /f/:key is the public page (no sign-in). /forms/fill/:id is the same form for members of the workspace. */
export default function FormFillPage({ publicMode }) {
  const { key, id } = useParams();
  const [form, setForm] = useState(null);
  const [err, setErr] = useState("");
  const [challenge, setChallenge] = useState(null);
  useEffect(() => { (publicMode ? pubFormGet(key) : frmFill(id)).then(async (f) => { if (publicMode && f.protect) { try { setChallenge((await pubFormChallenge(key)).challenge); } catch { /* the submit will say so */ } } setForm(f); }).catch(() => setErr("This form isn't available. It may be closed, or the link may be wrong.")); }, [publicMode, key, id]);
  if (err) return <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }}><p role="alert">{err}</p></main>;
  if (!form) return <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }} role="status">Loading…</main>;
  return (
    <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }}>
      <FormRunner form={form} honeypot={publicMode}
        onSubmit={async (a, hp, extra) => { if (!publicMode) return frmSubmit(id, a); const r = await pubFormSubmit(key, a, hp, { ...extra, challenge }); return r; }}
        onUpload={publicMode ? (file) => pubFormUpload(key, file) : undefined}
        onSaveDraft={(a) => (publicMode ? pubFormDraft(key, a) : frmDraft(id, a))}
        onResume={(code) => (publicMode ? pubFormResume(key, code) : frmResume(id, code))} />
    </main>
  );
}
