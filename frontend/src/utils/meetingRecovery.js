/**
 * What a person can do about a meeting that has nothing to process, in the order that usually helps most.
 * It never assumes a recording or transcript exists: a meeting can always be fixed, written up by hand or closed.
 * Pure, so it can be tested without a page.
 */
export function recoveryOptions(meeting, { ffConnected = false } = {}) {
  const m = meeting || {};
  const isMeet = m.provider === "GOOGLE_MEET";
  const out = [];
  if (isMeet) out.push({ id: "check-google", title: "Check Google Meet again", hint: "Transcripts can take a few minutes to appear after a meeting ends." });
  out.push({ id: "change-details", title: "It was at another time or on another link",
    hint: "Fix the time or the link and Prowosma looks again." });
  out.push({ id: "add-content", title: "I have a recording or a transcript", hint: "Upload it and you get the summary, decisions and actions." });
  out.push({ id: "write-notes", title: "I only have my own notes", hint: "Paste what you remember or wrote down. It's turned into a summary and actions." });
  if (ffConnected) out.push({ id: "fireflies", title: "A Fireflies recording exists", hint: "Import it from Fireflies on the Meetings page." });
  out.push({ id: "no-record", title: "It happened, but nothing was captured", hint: "Close it without notes. It stays in your list." });
  out.push({ id: "not-held", title: "It didn't take place", hint: "No-show, cancelled or moved. It stops asking for attention." });
  return out;
}

/** Why a meeting may show no trace, in plain words, by failure code. These are possible causes, not facts about this meeting. */
export function possibleCauses(errorCode) {
  switch (errorCode) {
    case "NO_MEET_SESSION":
      return ["The meeting was held at another time, or on another link.",
        "Nobody joined, or the meeting was cancelled.",
        "The meeting was hosted from a different Google account than the one connected here."];
    case "NO_TRANSCRIPT":
      return ["The host didn't turn transcription on during the meeting.",
        "Only the host or co-hosts can see a Google Meet transcript.",
        "The meeting ran without anyone speaking long enough to transcribe."];
    case "NOT_A_MEET_LINK":
    case "NOT_A_TEAMS_LINK":
      return ["The saved link isn't a meeting link this platform can look up."];
    case "TEAMS_MEETING_NOT_FOUND":
      return ["The meeting was held with another Microsoft account, or the link is for a different meeting."];
    default:
      return [];
  }
}

/** A short line for a meeting a person closed by hand. */
export function closedNote(meeting) {
  if (meeting?.status !== "CANCELLED") return null;
  if (meeting.closedReason === "NOT_HELD") return "Marked as not held. This meeting didn't take place.";
  if (meeting.closedReason === "NO_RECORD") return "Closed without notes. It took place, but nothing was captured.";
  return null;
}
