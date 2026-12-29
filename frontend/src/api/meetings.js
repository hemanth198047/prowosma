import client, { unwrapList } from "./client";

export const getMeetings      = (wsId, params) =>
  client.get("/meetings", { params: { workspaceId: wsId, ...params } });
// getMeetingsByDoc (GET /meetings/doc/{docId}) was removed — it had zero
// callers anywhere in the frontend, and no backend route ever matched it
// either (MeetingController only exposes root + /{id}, no /doc/{docId}
// sub-path), unlike api/decisions.js's getDecisionsByDoc which is actively
// called from Docs.jsx and has now had its matching backend endpoint built.
// Calendar: every meeting starting inside [from, to] (Dates, sent as UTC).
export const getMeetingsInRange = (from, to) =>
  client.get("/meetings", { params: { from: from.toISOString(), to: to.toISOString() } });
// Scheduling assistant: busy times (no titles) for these people between from and to.
export const getAvailability = (emails, from, to, excludeId) =>
  client.get("/meetings/availability", {
    params: { emails: emails.join(","), from: from.toISOString(), to: to.toISOString(), ...(excludeId ? { excludeId } : {}) },
  });
export const getMeeting       = (id)    => client.get(`/meetings/${id}`);
// repeat: DAILY | WEEKDAYS | WEEKLY | BIWEEKLY | MONTHLY with count 2–26 makes a series; the first meeting comes back.
// until: yyyy-mm-dd instead of a count (at most 104 meetings in a series).
export const createMeeting    = (data, repeat, count, until) =>
  client.post("/meetings", data, repeat ? { params: until ? { repeat, until } : { repeat, count } } : undefined);
// Turn a meeting that already exists into the first of a series / add more meetings after the last one of a series.
export const makeMeetingRepeat = (id, repeat, count, until) =>
  client.post(`/meetings/${id}/repeat`, null, { params: until ? { repeat, until } : { repeat, count } });
export const extendMeetingSeries = (id, count) => client.post(`/meetings/${id}/extend`, null, { params: { count } });
// scope "FOLLOWING" applies the change (or the delete) to this meeting and the later ones of its series.
export const updateMeeting    = (id, data, scope) =>
  client.put(`/meetings/${id}`, data, scope === "FOLLOWING" ? { params: { scope } } : undefined);
export const deleteMeeting    = (id, scope) =>
  client.delete(`/meetings/${id}`, scope === "FOLLOWING" ? { params: { scope } } : undefined);
// Mail the invitation again (to everyone, or just `emails`). Resolves { sent: [], failed: [] }.
export const resendMeetingInvites = (id, emails) =>
  client.post(`/meetings/${id}/resend-invites`, emails?.length ? { emails } : {});
export const completeMeeting  = (id)    => client.post(`/meetings/${id}/complete`);
export const addActionItem    = (id, data) => client.post(`/meetings/${id}/action-items`, data);
export const toggleActionItem = (id, itemId) => client.patch(`/meetings/${id}/action-items/${itemId}/toggle`);
export const extractMeeting   = (notes) => client.post("/ai/extract-meeting", { notes });
export const markActionConverted = (meetingId, itemId) =>
  client.patch(`/meetings/${meetingId}/action-items/${itemId}/toggle`);

// ── Meeting Continuity ──────────────────────────────────────────
// Pre-meeting "prepare" view — no meeting id needed yet.
export const getMeetingsPrepare = (projectIds) =>
  client.get("/meetings/prepare", { params: projectIds?.length ? { projectIds } : {} });

// Carry-forward context scoped to a specific (already-created) meeting.
export const getMeetingContinuity  = (id) => client.get(`/meetings/${id}/continuity`);
export const getMeetingWhatsChanged = (id) => client.get(`/meetings/${id}/whats-changed`);
export const getMeetingSummary      = (id) => client.get(`/meetings/${id}/summary`);
export const getMeetingsForProject  = (projectId, params) =>
  client.get(`/meetings/project/${projectId}`, { params });
export const getMeetingTrends = (days = 14) => client.get("/meetings/trends", { params: { days } });

// Project discussions (multi-project meeting content)
export const upsertProjectDiscussion = (meetingId, body) =>
  client.post(`/meetings/${meetingId}/projects`, body);

export const addActionItemForProject = (meetingId, projectId, body) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/action-items`, body);
export const carryActionItemIntoMeeting = (meetingId, projectId, actionItemId) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/action-items/${actionItemId}/carry`);

export const addBlockerForProject = (meetingId, projectId, body) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/blockers`, body);
export const carryBlockerIntoMeeting = (meetingId, projectId, raidId) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/blockers/${raidId}/carry`);

export const addDecisionForProject = (meetingId, projectId, body) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/decisions`, body);
export const carryDecisionIntoMeeting = (meetingId, projectId, decisionId) =>
  client.post(`/meetings/${meetingId}/projects/${projectId}/decisions/${decisionId}/carry`);

// Always-array helpers
export const fetchMeetings    = async (wsId, params) => unwrapList(await getMeetings(wsId, params));
