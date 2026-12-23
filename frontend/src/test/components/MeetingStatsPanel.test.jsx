import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const getUmaStats = vi.fn();
vi.mock("../../api/aiMeetingAssistant", () => ({ getUmaStats: (...a) => getUmaStats(...a) }));
import MeetingStatsPanel from "../../components/MeetingStatsPanel";

const STATS = { timed: true, spokenMs: 100000, longestMonologueSpeaker: "Asha", longestMonologueMs: 60000, cost: null,
  speakers: [{ name: "Asha", talkMs: 80000, talkShare: 0.8, words: 20, turns: 2, questions: 1 }, { name: "Ravi", talkMs: 20000, talkShare: 0.2, words: 5, turns: 1, questions: 0 }] };

beforeEach(() => { getUmaStats.mockReset(); getUmaStats.mockResolvedValue({ data: STATS }); });

describe("MeetingStatsPanel", () => {
  it("shows each speaker's share and time", async () => {
    render(<MeetingStatsPanel meetingId="m1" />);
    expect(await screen.findByText("Asha")).toBeTruthy();
    expect(screen.getByText("80%")).toBeTruthy();
    expect(screen.getByText("1:20")).toBeTruthy();
  });

  it("asks for the cost only with a rate", async () => {
    render(<MeetingStatsPanel meetingId="m1" />);
    await screen.findByText("Asha");
    getUmaStats.mockResolvedValue({ data: { ...STATS, cost: { total: 2250, people: 3, hours: 1.5, assumption: "x" } } });
    fireEvent.change(screen.getByLabelText(/Hourly rate/), { target: { value: "500" } });
    fireEvent.submit(screen.getByRole("form", { name: "Meeting cost" }));
    expect(await screen.findByText(/Estimated cost: 2250/)).toBeTruthy();
    await waitFor(() => expect(getUmaStats).toHaveBeenLastCalledWith("m1", "500"));
  });

  it("keeps the figures and the form when a rate is refused, so it can be corrected", async () => {
    render(<MeetingStatsPanel meetingId="m1" />);
    await screen.findByText("Asha");
    getUmaStats.mockRejectedValue({ response: { data: { message: "Enter an hourly rate between 0 and 1,000,000." } } });
    fireEvent.change(screen.getByLabelText(/Hourly rate/), { target: { value: "abc" } });
    fireEvent.submit(screen.getByRole("form", { name: "Meeting cost" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter an hourly rate between 0 and 1,000,000.");
    expect(screen.getByText("Asha")).toBeTruthy();
    expect(screen.getByLabelText(/Hourly rate/)).toBeTruthy();
  });

  it("asks again when the transcript changes", async () => {
    const { rerender } = render(<MeetingStatsPanel meetingId="m1" refreshKey="a" />);
    await screen.findByText("Asha");
    rerender(<MeetingStatsPanel meetingId="m1" refreshKey="b" />);
    await waitFor(() => expect(getUmaStats).toHaveBeenCalledTimes(2));
  });

  it("shows nothing when there is no transcript", async () => {
    getUmaStats.mockResolvedValue({ data: { ...STATS, speakers: [] } });
    const { container } = render(<MeetingStatsPanel meetingId="m1" />);
    await waitFor(() => expect(getUmaStats).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
});
