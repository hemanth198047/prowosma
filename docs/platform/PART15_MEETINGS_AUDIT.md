# Part 15 (Meetings) audit — 2026-12-23

Method: keyword and route audit of the code against MASTER_REQUIREMENTS Part 15. Not a browser or end-to-end run.

## Added in this batch
- Talk time per speaker, turns, questions raised, longest uninterrupted stretch: `GET /api/v2/meeting-assistant/meetings/{id}/stats` (`UmaStats`). Shares use segment times; transcripts without times fall back to word counts and say so.
- Meeting cost: only when the caller types an hourly rate. People = larger of speakers heard and people invited (the organiser is counted even if not on the list); hours = meeting length. No salary data is stored or guessed.
- UI: "Who spoke" panel on an AI Meeting Assistant meeting that has a transcript.

## Present before (traced to routes and API functions; behaviour not re-tested here)
- AI Meeting Assistant: upload, import (including text and files), Fireflies import, in-browser capture of meeting audio (`/meetings/capture`, `AiMeetingRecorder`), link and instant meetings, scheduling, time zones, consent and retention, speaker labels and transcript editing, summaries, export to Markdown/Word and other formats (`/meetings/{id}/export`; a download, not a saved workspace document).
- Conversions: action items to project tasks (`approve`, `link`), decisions to the project decision log (`decisions/{id}/log`), risks to the project RAID log (`risks/{id}/raid`), and a project's meetings list.
- Notes meetings (older `Meeting` model): agendas, reminders, invitations (fixed in 12bd8d8a).
- Not re-checked in this audit: agendas/templates and availability behaviour, Teams/Zoom/Outlook specifics.

## Not built (stays pending)
- Meeting-to-CRM-activity conversion (no link from a meeting to a CRM deal, contact or activity was found). Meeting-to-document is only a file export, not a saved workspace document.
- Live captions during a meeting.
- A "meeting effectiveness" score. Only the raw stats above exist; no score is invented.
- Unanswered-question tracking beyond listing questions raised (no follow-up status).
- Knowledge extraction into a searchable knowledge base.

## Evaluation items (Part 15 says "evaluate")
- Own meeting rooms / WebRTC: not built. It needs a media server (SFU) and TURN service, which cost money and need hosting decisions. Recommendation: keep linking to Google Meet, Teams and Zoom. Revisit only if the client asks.
- Local transcription: not built. It needs a speech model hosted on the server (CPU/GPU cost). Transcripts currently come from uploads, imports, connected providers and in-browser capture of meeting audio (recorded by the person, not by a bot).

## Correction note
The first version of this document wrongly said project and document conversion were missing and that capture did not exist; the keyword audit had missed `logUmaDecision`, `logUmaRisk`, `linkUmaActionToTask` and `startUmaCapture`. Corrected after tracing the routes.
