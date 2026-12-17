const pl = (n, w) => `${n} ${w}${n === 1 ? "" : "s"}`;

/** "3 days late" / "due today" style label for a late item. */
export const lateLabel = (days) => (days <= 0 ? "Due today" : `${pl(days, "day")} late`);

/** The link that opens the Schedule dialog on Meetings, ready to fill in for a check-in about one late task. */
export function checkInLink(item) {
  const q = new URLSearchParams({ add: "schedule", title: `Check-in: ${item.title}` });
  if (item.projectId) q.set("projectId", item.projectId);
  q.set("about", item.title);
  return `/meetings?${q.toString()}`;
}

/** One line for the card header from the counts the server worked out. Says nothing it can't back up. */
export function headline(data) {
  if (!data || !data.total) return "";
  const parts = [`${pl(data.total, "task")} overdue`];
  if (data.counts?.blocking) parts.push(`${data.counts.blocking} holding up other work`);
  return parts.join(" · ");
}
