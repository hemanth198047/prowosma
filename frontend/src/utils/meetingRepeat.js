/** How a scheduled meeting can repeat. The server checks the same rules; these only help the person pick. */
export const REPEAT_OPTIONS = [
  { value: "NONE", label: "Doesn't repeat" },
  { value: "WEEKDAYS", label: "Every weekday" },
  { value: "WEEKLY", label: "Weekly" },
  { value: "BIWEEKLY", label: "Every two weeks" },
  { value: "MONTHLY", label: "Monthly" },
];
export const MAX_REPEATS = 26;

const LABEL = { WEEKDAYS: "every weekday", WEEKLY: "weekly", BIWEEKLY: "every two weeks", MONTHLY: "monthly" };

/** "Repeats weekly · 3 of 8", or null when the meeting isn't part of a series. */
export function seriesText(m) {
  const label = LABEL[m?.seriesFrequency] || m?.repeats;
  if (!m?.seriesId || !label) return null;
  return m.seriesIndex && m.seriesSize ? `Repeats ${label} · ${m.seriesIndex} of ${m.seriesSize}` : `Repeats ${label}`;
}

/** What is sent to the server for the repeat part of the form. Nothing when the meeting doesn't repeat. */
export function repeatPayload(repeat, count) {
  if (!repeat || repeat === "NONE") return {};
  const n = Math.max(2, Math.min(MAX_REPEATS, parseInt(count, 10) || 4));
  return { repeat, occurrences: n };
}
