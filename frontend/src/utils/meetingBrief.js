/** Helpers for the "Before your next meeting" brief. Pure, so they can be tested without a page. */

export const KIND_LABEL = {
  OVERDUE: "Overdue", BLOCKER: "Blocker", REVIEW: "Unconfirmed", DECISION: "Decide", ACTION: "In progress", QUESTION: "Unanswered", RISK: "Risk",
};
export const URGENT_KINDS = new Set(["OVERDUE", "BLOCKER", "REVIEW", "DECISION"]);

/** "in 25 minutes", "in 3 hours", "tomorrow", "in 4 days", or "started 20 minutes ago". */
export function relativeWhen(minutesAway) {
  if (minutesAway == null) return "";
  const m = Math.round(minutesAway);
  if (m < 0) return m > -60 ? `started ${-m} minute${-m === 1 ? "" : "s"} ago` : "started earlier";
  if (m < 1) return "starting now";
  if (m < 60) return `in ${m} minute${m === 1 ? "" : "s"}`;
  if (m < 60 * 24) { const h = Math.round(m / 60); return `in ${h} hour${h === 1 ? "" : "s"}`; }
  const d = Math.round(m / (60 * 24));
  return d === 1 ? "tomorrow" : `in ${d} days`;
}

/** The brief as plain text a person can paste into an invite or a chat. Only what the brief already says. */
export function agendaText(brief) {
  if (!brief?.next) return "";
  const lines = [`${brief.next.title}: to raise`];
  (brief.points || []).forEach((p, i) => lines.push(`${i + 1}. ${p.text}${p.meta ? ` (${p.meta})` : ""}`));
  if (lines.length === 1) lines.push("Nothing carried over from earlier meetings.");
  return lines.join("\n");
}
