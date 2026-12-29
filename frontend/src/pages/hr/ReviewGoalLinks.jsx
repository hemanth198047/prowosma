import { useEffect, useState } from "react";
import { pfLinkGoals } from "../../api/hr";
import { fetchGoals } from "../../api/goals";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

/** Goals linked to a review: shown to everyone who can see the review; the manager or HR picks them until the review is shared. Linking never changes a rating. */
export default function ReviewGoalLinks({ review, onSaved }) {
  const { show } = useToast();
  const linked = Array.isArray(review?.goals) ? review.goals : [];
  const canEdit = !!review?.canManage && !review?.isSelf && !["SHARED", "ACKNOWLEDGED"].includes(review?.status);
  const [all, setAll] = useState(null);
  const [pick, setPick] = useState(linked.map((g) => g.id));
  useEffect(() => { setPick((Array.isArray(review?.goals) ? review.goals : []).map((g) => g.id)); }, [review]);
  useEffect(() => {
    if (!canEdit) return;
    fetchGoals({}).then((x) => setAll(Array.isArray(x) ? x : [])).catch(() => setAll([]));
  }, [canEdit]);
  async function save() {
    try { const r = await pfLinkGoals(review.id, pick); show("Goals linked.", "success"); if (onSaved) onSaved(r); }
    catch (e) { show(apiErrorMessage(e, "Couldn't link the goals."), "error"); }
  }
  if (!linked.length && !canEdit) return null;
  return (
    <div>
      <h4>Goals this review looked at</h4>
      {linked.length === 0 ? <p className="crm-muted">None linked yet.</p> : (
        <ul>{linked.map((g) => <li key={g.id}>{g.title} · {g.progress}% · {String(g.status || "").toLowerCase()}{g.quarter ? ` · ${g.quarter}` : ""}</li>)}</ul>
      )}
      {canEdit && (
        <>
          <select multiple size={6} aria-label="Goals to link" value={pick} onChange={(e) => setPick([...e.target.selectedOptions].map((o) => o.value))}>
            {(all || []).map((g) => <option key={g.id} value={g.id}>{g.title}</option>)}
          </select>
          <p className="crm-muted">Up to 10. Linking shows the goals next to the review; it does not change any rating.</p>
          <button type="button" className="btn-secondary" disabled={pick.length > 10} onClick={save}>Save linked goals</button>
        </>
      )}
    </div>
  );
}
