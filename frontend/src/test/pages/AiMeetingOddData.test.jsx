// SIMULATED: the API is mocked. These tests check what the page shows and sends, not the real backend
// (that is covered by the backend tests and the real end-to-end run in docs/universal-meeting-assistant).
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";
import { Link, MemoryRouter, Route, Routes } from "react-router-dom";

const toastShow = vi.fn();
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: toastShow }) }));
vi.mock("../../hooks/useConfirm", () => ({ useConfirm: () => () => Promise.resolve(true) }));
vi.mock("../../api/team", () => ({ getTeamMembers: () => Promise.resolve({ data: [{ id: "m1", name: "Ravi Kumar", role: "MEMBER" }, { id: "m2", name: "Jordan Lee", role: "MEMBER" }] }) }));
// The real endpoint wraps its list ({ data: [...] }): the page must unwrap it (it didn't, and the picker was always empty).
vi.mock("../../api/projects", () => ({ getProjects: () => Promise.resolve({ data: { data: [
  { id: "p1", name: "Website relaunch", status: "ACTIVE" },
  { id: "p2", name: "Old brochure", status: "COMPLETED" },
  { id: "p3", name: "Archived thing", status: "ACTIVE", archived: true },
  { id: "p4", name: "Customer Portal Development", status: "ACTIVE" },
], total: 4 } }) }));

const api = vi.hoisted(() => ({
  getUmaDashboard: vi.fn(), getUmaMeeting: vi.fn(), getUmaProviders: vi.fn(), uploadUmaRecording: vi.fn(),
  approveUmaAction: vi.fn(), editUmaAction: vi.fn(), askUma: vi.fn(), retryUmaMeeting: vi.fn(),
  getUmaFireflies: vi.fn(), sendUmaNotetaker: vi.fn(), fetchUmaGoogle: vi.fn(),
  getUmaGoogle: vi.fn(), checkUmaMeeting: vi.fn(), startUmaInstantMeeting: vi.fn(), detectUmaLink: vi.fn(), registerUmaLink: vi.fn(), scheduleUmaMeeting: vi.fn(), setUmaAutoFireflies: vi.fn(),
  getUmaMicrosoft: vi.fn(), getUmaAutomationSettings: vi.fn(), saveUmaMyPreferences: vi.fn(), saveUmaWorkspaceAutomation: vi.fn(), decideUmaProject: vi.fn(),
  setUmaMeetingProject: vi.fn(), cancelUmaSeries: vi.fn(), changeUmaMeetingDetails: vi.fn(), closeUmaMeeting: vi.fn(), reopenUmaMeeting: vi.fn(), attachUmaTranscriptText: vi.fn(),
  deleteUmaMeetings: vi.fn(), previewUmaCleanup: vi.fn(), clearUmaOldMeetings: vi.fn(), startedUmaMeeting: vi.fn(), resendUmaInvites: vi.fn(),
}));
vi.mock("../../api/aiMeetingAssistant", () => ({
  getUmaStats: vi.fn(() => Promise.resolve({ data: { timed: true, speakers: [] } })),
  ...Object.fromEntries(["addUmaRecording", "importUmaTranscriptText", "importUmaTranscriptFile", "completeUmaGoogle", "setUmaGooglePrefs", "syncUmaCalendar",
    "regenerateUmaMeeting", "cancelUmaMeeting", "stopUmaMeeting", "startedUmaMeeting", "completeUmaMeeting", "deleteUmaMeeting", "shareUmaMeeting", "editUmaSegment",
    "rejectUmaAction", "approveUmaActions", "exportUma", "getUmaFirefliesRecent", "importUmaFireflies",
    "startUmaCapture", "uploadUmaPiece", "finishUmaCapture", "saveUmaFirefliesKey", "removeUmaFireflies", "getUmaGoogle",
    "authorizeUmaGoogle", "disconnectUmaGoogle", "createUmaNotes", "editUmaSummary", "restoreUmaSummary", "logUmaDecision",
    "logUmaRisk", "getUmaSimilarTasks", "linkUmaActionToTask", "getUmaProjectMeetings"].map((k) => [k, vi.fn()])),
  // Read by the parts Meetings took over (open items, prepare, trends, continuity): empty answers by default.
  getUmaOpenActions: vi.fn(() => Promise.resolve({ data: [] })),
  getUmaTrends: vi.fn(() => Promise.resolve({ data: [] })),
  getUmaPrepare: vi.fn(() => Promise.resolve({ data: {} })),
  getUmaBrief: vi.fn(() => Promise.resolve({ data: {} })),
  getUmaContinuity: vi.fn(() => Promise.resolve({ data: {} })),
  ...api,
}));

import AiMeetingAssistant from "../../pages/AiMeetingAssistant";
import React from "react";

// SIMULATED: every field of every meeting the server sends is replaced, one at a time, with something a real server (or an older record) can produce. The page must never crash.
class Boundary extends React.Component {
  constructor(p) { super(p); this.state = { error: null }; }
  static getDerivedStateFromError(error) { return { error }; }
  render() { return this.state.error ? <div data-testid="crashed">{String(this.state.error?.message || this.state.error)}</div> : this.props.children; }
}
const ready = { enabled: true, transcriptionReady: true, aiReady: true, maxUploadMb: 500 };
const row = () => ({ id: "m1", title: "Weekly sync", status: "COMPLETED", statusLabel: "Completed", statusDetail: "Done", source: "MEETING_LINK", provider: "GOOGLE_MEET",
  meetingAt: "2026-11-16T09:00:00Z", meetingEndAt: "2026-11-16T10:00:00Z", durationMs: 3600000, joinable: true, meetingUrl: "https://meet.google.com/abc-defg-hij", calendarLink: "https://calendar.google.com/x",
  canManage: true, visibility: "WORKSPACE", progressPercent: 50, liveState: "LIVE", autoFireflies: true, recoveryHint: "Try again", meetingType: "STANDUP", attendees: ["a@b.com"],
  transcript: { segmentCount: 2, speakersKnown: false }, recording: { durationMs: 1000, bytes: 10 }, projectId: "p1", projectName: "Web" });
const pending = () => ({ id: "a1", title: "Do it", meetingId: "m1", meetingTitle: "Weekly sync", status: "PENDING", ownerSpoken: "Ravi", dueDate: "2026-11-20", priority: "HIGH", confidence: "HIGH", evidence: [1] });
const BAD = [null, 5, "text", {}, [], true, [null], [{}]];
const LISTS = ["upcoming", "inProgress", "awaitingReview", "failed", "recent"];
const crashes = [];

async function tryDash(label, dashboard, path = "/meetings") {
  api.getUmaDashboard.mockResolvedValue({ data: dashboard });
  const view = render(<Boundary><MemoryRouter initialEntries={[path]}><Routes><Route path="/meetings" element={<AiMeetingAssistant />} /><Route path="/meetings/:id" element={<AiMeetingAssistant />} /></Routes></MemoryRouter></Boundary>);
  await new Promise((r) => setTimeout(r, 25));
  const c = view.queryByTestId("crashed");
  if (c) crashes.push(`${label}: ${c.textContent.slice(0, 120)}`);
  view.unmount();
}

describe("Meetings screen survives odd server data", () => {
  beforeEach(() => {
    Object.values(api).forEach((f) => f.mockReset());
    api.getUmaProviders.mockResolvedValue({ data: [] });
    api.getUmaFireflies.mockResolvedValue({ data: { connected: false } });
    api.getUmaGoogle.mockResolvedValue({ data: { connected: false, configured: true } });
    api.getUmaMicrosoft.mockResolvedValue({ data: { connected: false, configured: true } });
    api.getUmaAutomationSettings.mockResolvedValue({ data: { mine: {}, workspace: {}, canChangeWorkspace: true } });
  });

  it("every field of every row, and every list, with odd values", async () => {
    crashes.length = 0;
    const base = () => ({ upcoming: [row()], inProgress: [row()], awaitingReview: [row()], failed: [row()], recent: [row()], pendingActions: [pending()], readiness: ready, canCreate: true, retentionDays: 15 });
    for (const k of Object.keys(base())) for (const b of BAD) { const d = base(); d[k] = b; await tryDash(`dashboard.${k}=${JSON.stringify(b)}`, d); }
    for (const l of LISTS) for (const f of Object.keys(row())) for (const b of [null, 5, "text", {}, []]) { const d = base(); d[l] = [{ ...row(), [f]: b }]; await tryDash(`${l}[0].${f}=${JSON.stringify(b)}`, d); }
    for (const f of Object.keys(pending())) for (const b of [null, 5, {}, []]) { const d = base(); d.pendingActions = [{ ...pending(), [f]: b }]; await tryDash(`pendingActions[0].${f}=${JSON.stringify(b)}`, d); }
    for (const f of ["enabled", "transcriptionReady", "aiReady", "maxUploadMb", "transcriptionReason"]) for (const b of [null, "x", {}]) { const d = base(); d.readiness = { ...ready, [f]: b }; await tryDash(`readiness.${f}=${JSON.stringify(b)}`, d); }
    expect(crashes).toEqual([]);
  }, 600000);

  it("an open meeting: every part of it with odd values", async () => {
    crashes.length = 0;
    const detail = () => ({
      meeting: { id: "x1", title: "Weekly sync", status: "REVIEW_READY", statusDetail: "ready", source: "RECORDING_UPLOAD", meetingAt: "2026-11-16T09:00:00Z", canManage: true, visibility: "WORKSPACE",
        transcript: { segmentCount: 2, speakersKnown: false }, recording: null, attendees: ["a@b.com"], projectId: "p1" },
      statusLabel: "Ready for review", canManage: true,
      segments: [{ seq: 1, startMs: 0, text: "Hello", speaker: "Ravi" }, { seq: 2, startMs: 26000, text: "Plan" }],
      questions: [{ id: "q1", question: "When?", answer: "Friday", evidence: [1] }],
      insights: { summary: "Agreed.", version: 1, model: "m", droppedForMissingEvidence: 0, warnings: ["w"], notes: [{ id: "n1", text: "note", evidence: [1] }], risks: [{ id: "r1", text: "risk", evidence: [1] }],
        questions: [{ id: "k1", text: "q", evidence: [1] }], followUps: [{ id: "f1", text: "f", evidence: [1] }],
        decisions: [{ id: "d1", text: "Launch", evidence: [2] }],
        actions: [{ id: "a1", title: "Do it", status: "PENDING", ownerSpoken: "Ravi", ownerState: "SUGGESTED", ownerMemberId: null, ownerCandidates: [{ memberId: "m1", name: "Ravi" }], dueSpoken: "Fri", dueDate: "2026-11-20", priority: "HIGH", confidence: "HIGH", evidence: [2] }] },
    });
    const run = async (label, d) => {
      api.getUmaMeeting.mockResolvedValue({ data: d });
      await tryDash(label, { upcoming: [], inProgress: [], awaitingReview: [], failed: [], recent: [], pendingActions: [], readiness: ready, canCreate: true }, "/meetings/x1");
    };
    for (const k of Object.keys(detail())) for (const b of [null, 5, "text", {}, [], [null]]) { const d = detail(); d[k] = b; await run(`detail.${k}=${JSON.stringify(b)}`, d); }
    for (const k of Object.keys(detail().insights)) for (const b of [null, 5, "text", {}, [null], [{}]]) { const d = detail(); d.insights[k] = b; await run(`insights.${k}=${JSON.stringify(b)}`, d); }
    for (const k of Object.keys(detail().meeting)) for (const b of [null, 5, {}, []]) { const d = detail(); d.meeting[k] = b; await run(`meeting.${k}=${JSON.stringify(b)}`, d); }
    for (const k of Object.keys(detail().insights.actions[0])) for (const b of [null, 5, {}, []]) { const d = detail(); d.insights.actions[0][k] = b; await run(`action.${k}=${JSON.stringify(b)}`, d); }
    for (const k of Object.keys(detail().segments[0])) for (const b of [null, 5, {}, []]) { const d = detail(); d.segments[0][k] = b; await run(`segment.${k}=${JSON.stringify(b)}`, d); }
    expect(crashes).toEqual([]);
  }, 900000);
});
