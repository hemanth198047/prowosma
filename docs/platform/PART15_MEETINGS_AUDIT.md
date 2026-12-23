# Part 15 (Meetings) audit — 2026-12-23

Method: keyword and route audit of the code against MASTER_REQUIREMENTS Part 15. Not a browser or end-to-end run.

## Added in this batch
- Talk time per speaker, turns, questions raised, longest uninterrupted stretch: `GET /api/v2/meeting-assistant/meetings/{id}/stats` (`UmaStats`). Shares use segment times; transcripts without times fall back to word counts and say so.
- Meeting cost: only when the caller types an hourly rate. People = larger of speakers heard and attendees invited; hours = meeting length. No salary data is stored or guessed.
- UI: "Who spoke" panel on an AI Meeting Assistant meeting that has a transcript.

## Present before (found by route/keyword audit; behaviour not re-tested here)
Agendas, templates, scheduling and availability, time zones, reminders, consent and retention, speaker labels, transcript editing, summaries, action-item to task conversion, Google/Teams/Zoom/Outlook link handling, invitations (fixed in 12bd8d8a).

## Not built (stays pending)
- Meeting-to-project, meeting-to-CRM-activity and meeting-to-document conversion (action items to tasks exist; the others do not).
- Live captions during a meeting.
- A "meeting effectiveness" score. Only the raw stats above exist; no score is invented.
- Unanswered-question tracking beyond listing questions raised (no follow-up status).
- Knowledge extraction into a searchable knowledge base.

## Evaluation items (Part 15 says "evaluate")
- Own meeting rooms / WebRTC: not built. It needs a media server (SFU) and TURN service, which cost money and need hosting decisions. Recommendation: keep linking to Google Meet, Teams and Zoom. Revisit only if the client asks.
- Local transcription: not built. It needs a speech model hosted on the server (CPU/GPU cost). Transcripts currently come from uploads, imports and connected providers.
