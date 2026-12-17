import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const getBrief = vi.fn();
const setProject = vi.fn();
vi.mock("../../api/aiMeetingAssistant", () => ({ getUmaBrief: (...a) => getBrief(...a), setUmaMeetingProject: (...a) => setProject(...a) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import NextMeetingBrief from "../../components/meetings/NextMeetingBrief";
import { agendaText, relativeWhen } from "../../utils/meetingBrief";

const base = {
  next: { id: "n1", title: "Weekly sync", meetingAt: "2026-11-30T10:00:00Z", minutesAway: 90, attendees: ["a@x.com", "b@x.com"], repeats: "weekly" },
  upcoming: [{ id: "n2", title: "Design review", meetingAt: "2026-12-01T10:00:00Z" }],
  headline: "2 things need attention before Weekly sync", reason: "ATTENTION", counts: { attention: 2 },
  points: [
    { kind: "OVERDUE", text: "Send the revised quote", meta: "Priya · 3 days late", meetingId: "l1" },
    { kind: "QUESTION", text: "Who signs off the budget?", meta: "Raised in the last meeting", meetingId: "l1" },
  ],
  last: { id: "l1", title: "Weekly sync", meetingAt: "2026-11-23T10:00:00Z", summary: "We agreed to move the launch to March.", decisions: ["Launch moves to March"] },
};
const renderIt = (projects = []) => render(<MemoryRouter><NextMeetingBrief projects={projects} /></MemoryRouter>);

describe("NextMeetingBrief", () => {
  beforeEach(() => { getBrief.mockReset(); setProject.mockReset(); });

  it("briefs the next meeting without being asked to choose anything", async () => {
    getBrief.mockResolvedValue({ data: base });
    renderIt();
    expect(await screen.findByText("2 things need attention before Weekly sync")).toBeInTheDocument();
    expect(getBrief).toHaveBeenCalledWith(undefined);
    expect(screen.getByText("Send the revised quote")).toBeInTheDocument();
    expect(screen.getByText("Priya · 3 days late")).toBeInTheDocument();
    expect(screen.getByText("Overdue")).toBeInTheDocument();
    expect(screen.getByText("We agreed to move the launch to March.")).toBeInTheDocument();
    expect(screen.getByText("Decided: Launch moves to March")).toBeInTheDocument();
    expect(screen.getByText(/2 invited/)).toBeInTheDocument();
  });

  it("lets the person brief a different upcoming meeting", async () => {
    getBrief.mockResolvedValue({ data: base });
    renderIt();
    fireEvent.change(await screen.findByLabelText("Brief me for a different meeting"), { target: { value: "n2" } });
    await waitFor(() => expect(getBrief).toHaveBeenLastCalledWith("n2"));
  });

  it("says plainly why there is nothing to show", async () => {
    getBrief.mockResolvedValue({ data: { next: base.next, upcoming: [], points: [], headline: "No history to show for Weekly sync", reason: "NO_CONTEXT", counts: {} } });
    renderIt();
    expect(await screen.findByText(/isn't linked to a project/)).toBeInTheDocument();
    expect(screen.queryByText("What to raise")).not.toBeInTheDocument();
  });

  it("offers to link a meeting from Google to the project its title names, in one click", async () => {
    const next = { id: "n1", title: "Sales and Marketing - Team Meeting", meetingAt: "2026-11-30T10:00:00Z", minutesAway: 90, attendees: [], canManage: true };
    getBrief.mockResolvedValue({ data: { next, upcoming: [], points: [], headline: "No history to show", reason: "NO_CONTEXT", counts: {} } });
    setProject.mockResolvedValue({ data: {} });
    renderIt([{ id: "p1", name: "Sales and Marketing" }, { id: "p2", name: "Website" }]);
    fireEvent.click(await screen.findByRole("button", { name: /Link to "Sales and Marketing"/ }));
    await waitFor(() => expect(setProject).toHaveBeenCalledWith("n1", "p1", false));
  });

  it("lets the person choose any project, and links the whole series for a repeating meeting", async () => {
    const next = { id: "n1", title: "Weekly sync", seriesId: "s1", meetingAt: "2026-11-30T10:00:00Z", minutesAway: 90, attendees: [], canManage: true };
    getBrief.mockResolvedValue({ data: { next, upcoming: [], points: [], headline: "No history", reason: "NO_CONTEXT", counts: {} } });
    setProject.mockResolvedValue({ data: {} });
    renderIt([{ id: "p1", name: "Sales" }, { id: "p2", name: "Website" }]);
    fireEvent.change(await screen.findByLabelText("Project to link this meeting to"), { target: { value: "p2" } });
    fireEvent.click(screen.getByRole("button", { name: "Link" }));
    await waitFor(() => expect(setProject).toHaveBeenCalledWith("n1", "p2", true));
  });

  it("doesn't offer linking to someone who can't change the meeting", async () => {
    const next = { id: "n1", title: "Weekly sync", meetingAt: "2026-11-30T10:00:00Z", minutesAway: 90, attendees: [], canManage: false };
    getBrief.mockResolvedValue({ data: { next, upcoming: [], points: [], headline: "No history", reason: "NO_CONTEXT", counts: {} } });
    renderIt([{ id: "p1", name: "Sales" }]);
    await screen.findByText(/isn't linked to a project/);
    expect(screen.queryByRole("button", { name: "Link" })).not.toBeInTheDocument();
  });

  it("says so when no meeting is coming up", async () => {
    getBrief.mockResolvedValue({ data: { upcoming: [], points: [], headline: "No meeting coming up, and nothing is waiting on you", reason: "NO_UPCOMING", counts: {} } });
    renderIt();
    expect(await screen.findByText("No meeting coming up, and nothing is waiting on you")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Copy as agenda/ })).not.toBeInTheDocument();
  });

  it("says when the brief can't be loaded, instead of staying empty", async () => {
    getBrief.mockRejectedValue(new Error("down"));
    renderIt();
    expect(await screen.findByText(/couldn't be loaded/)).toBeInTheDocument();
  });
});

describe("agendaText / relativeWhen", () => {
  it("turns the brief into a pasteable agenda from what it already says", () => {
    expect(agendaText(base)).toBe("Weekly sync: to raise\n1. Send the revised quote (Priya · 3 days late)\n2. Who signs off the budget? (Raised in the last meeting)");
    expect(agendaText({ next: base.next, points: [] })).toContain("Nothing carried over");
    expect(agendaText({})).toBe("");
  });
  it("describes how soon a meeting is", () => {
    expect(relativeWhen(25)).toBe("in 25 minutes");
    expect(relativeWhen(180)).toBe("in 3 hours");
    expect(relativeWhen(60 * 24)).toBe("tomorrow");
    expect(relativeWhen(-20)).toBe("started 20 minutes ago");
    expect(relativeWhen(null)).toBe("");
  });
});
