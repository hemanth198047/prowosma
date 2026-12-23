import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import FormRunner from "../components/FormRunner";
import { frmDraft, frmFill, frmResume, frmSubmit, pubFormDraft, pubFormGet, pubFormResume, pubFormSubmit } from "../api/ops";

/** /f/:key is the public page (no sign-in). /forms/fill/:id is the same form for members of the workspace. */
export default function FormFillPage({ publicMode }) {
  const { key, id } = useParams();
  const [form, setForm] = useState(null);
  const [err, setErr] = useState("");
  useEffect(() => { (publicMode ? pubFormGet(key) : frmFill(id)).then(setForm).catch(() => setErr("This form isn't available. It may be closed, or the link may be wrong.")); }, [publicMode, key, id]);
  if (err) return <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }}><p role="alert">{err}</p></main>;
  if (!form) return <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }} role="status">Loading…</main>;
  return (
    <main style={{ maxWidth: 640, margin: "40px auto", padding: 16 }}>
      <FormRunner form={form} honeypot={publicMode}
        onSubmit={(a, hp) => (publicMode ? pubFormSubmit(key, a, hp) : frmSubmit(id, a))}
        onSaveDraft={(a) => (publicMode ? pubFormDraft(key, a) : frmDraft(id, a))}
        onResume={(code) => (publicMode ? pubFormResume(key, code) : frmResume(id, code))} />
    </main>
  );
}
