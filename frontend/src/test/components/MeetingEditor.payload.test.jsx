// The calendar's New-meeting form: what it sends to the server. (API mocked: the real backend is covered by MeetingLifecycleApiTest and the browser run.)
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

vi.mock("../../hooks/useConfirm", () => ({ useConfirm: () => () => Promise.resolve(true) }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com", name: "Me" } }) }));
vi.mock("../../api/meetings", () => ({ getMeetingAvailability: vi.fn(() => Promise.resolve({ data: [] })) }));
import MeetingEditor from "../../components/calendar/MeetingEditor";

const slot = () => ({ start: new Date("2030-11-30T15:00:00"), end: new Date("2030-11-30T15:45:00") });

describe("MeetingEditor saves what the server needs", () => {
  let onSave;
  beforeEach(() => { onSave = vi.fn(() => Promise.resolve()); });
  const open = () => render(<MeetingEditor meeting={null} slot={slot()} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);

  it("sends title, the start in UTC, the length, the attendees and the browser's time zone", async () => {
    open();
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "  Kickoff  " } });
    const att = screen.getByLabelText("Invite attendees");
    for (const a of ["a@x.com", "A@X.com", "b@x.com"]) { fireEvent.change(att, { target: { value: a } }); fireEvent.keyDown(att, { key: "Enter" }); }
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    const p = onSave.mock.calls[0][0];
    expect(p.title).toBe("Kickoff");
    expect(p.durationMins).toBe(45);
    expect(p.meetingDate).toBe(new Date("2030-11-30T15:00:00").toISOString());   // local time sent as an exact UTC instant
    expect(p.timezone).toBe(Intl.DateTimeFormat().resolvedOptions().timeZone);
    expect(p.attendees.map((x) => x.toLowerCase()).sort()).toEqual(["a@x.com", "b@x.com"]);   // no duplicate invitation for the same address
  });

  it("won't save without a title", async () => {
    open();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
    expect(onSave).not.toHaveBeenCalled();
  });
});

describe("Repeating meetings in the calendar form", () => {
  const slot2 = () => ({ start: new Date("2030-11-30T15:00:00"), end: new Date("2030-11-30T15:45:00") });
  it("shows a Repeat choice on a new meeting and sends it with the count", async () => {
    const onSave = vi.fn(() => Promise.resolve());
    render(<MeetingEditor meeting={null} slot={slot2()} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);
    expect(screen.getByLabelText("Repeat")).toHaveValue("");
    expect(screen.queryByLabelText("Number of meetings")).toBeNull();
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "Standup" } });
    fireEvent.change(screen.getByLabelText("Repeat"), { target: { value: "WEEKLY" } });
    fireEvent.change(screen.getByLabelText("Number of meetings"), { target: { value: "99" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][0]).toMatchObject({ repeat: "WEEKLY", repeatCount: 26 });   // capped at what the server allows
  });
  it("sends no repeat when it is left at 'Does not repeat'", async () => {
    const onSave = vi.fn(() => Promise.resolve());
    render(<MeetingEditor meeting={null} slot={slot2()} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "One-off" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][0].repeat).toBeUndefined();
  });
  it("on a meeting of a series, offers 'this only' or 'this and following' and sends the choice", async () => {
    const onSave = vi.fn(() => Promise.resolve());
    const m = { id: "m2", title: "Standup", meetingDate: "2030-11-30T15:00:00", durationMins: 45, attendees: [], seriesId: "s1", seriesIndex: 2, seriesCount: 4, seriesFrequency: "WEEKLY" };
    render(<MeetingEditor meeting={m} slot={null} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);
    expect(screen.queryByLabelText("Repeat")).toBeNull();
    expect(screen.getByText(/Meeting 2 of 4, repeats every week/)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Apply changes to"), { target: { value: "FOLLOWING" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][0].scope).toBe("FOLLOWING");
  });
  it("a single meeting has no 'apply to' choice (only a Repeat choice)", () => {
    const m = { id: "m1", title: "One", meetingDate: "2030-11-30T15:00:00", durationMins: 30, attendees: [] };
    render(<MeetingEditor meeting={m} slot={null} projects={[]} team={[]} meetings={[]} onSave={() => {}} onClose={() => {}} />);
    expect(screen.queryByLabelText("Apply changes to")).toBeNull();
    expect(screen.getByLabelText("Repeat")).toBeInTheDocument();
  });
});

describe("Repeat: end date, existing meetings, add more", () => {
  const slot3 = () => ({ start: new Date("2030-11-30T15:00:00"), end: new Date("2030-11-30T15:45:00") });
  it("can stop on a date instead of after a number of meetings, and needs the date", async () => {
    const onSave = vi.fn(() => Promise.resolve());
    render(<MeetingEditor meeting={null} slot={slot3()} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "Standup" } });
    fireEvent.change(screen.getByLabelText("Repeat"), { target: { value: "WEEKLY" } });
    fireEvent.change(screen.getByLabelText("Stop repeating"), { target: { value: "DATE" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByText(/Pick the date/)).toBeInTheDocument();
    expect(onSave).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Repeat until"), { target: { value: "2031-03-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    const p = onSave.mock.calls[0][0];
    expect(p.repeat).toBe("WEEKLY"); expect(p.repeatUntil).toBe("2031-03-01"); expect(p.repeatCount).toBeUndefined();
  });
  it("an existing single meeting can be made to repeat", async () => {
    const onSave = vi.fn(() => Promise.resolve());
    const m = { id: "m1", title: "Old", meetingDate: "2030-11-30T15:00:00", durationMins: 30, attendees: [] };
    render(<MeetingEditor meeting={m} slot={null} projects={[]} team={[]} meetings={[]} onSave={onSave} onClose={() => {}} />);
    fireEvent.change(screen.getByLabelText("Repeat"), { target: { value: "MONTHLY" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][0]).toMatchObject({ repeat: "MONTHLY", repeatCount: 8 });
  });
  it("offers 'Add more meetings' only on the last meeting of a series", () => {
    const base = { title: "S", meetingDate: "2030-11-30T15:00:00", durationMins: 30, attendees: [], seriesId: "s", seriesCount: 3, seriesFrequency: "WEEKLY" };
    const { unmount } = render(<MeetingEditor meeting={{ ...base, id: "a", seriesIndex: 2 }} slot={null} projects={[]} team={[]} meetings={[]} onSave={() => {}} onExtend={() => {}} onClose={() => {}} />);
    expect(screen.queryByRole("button", { name: "Add more meetings" })).toBeNull();
    unmount();
    const onExtend = vi.fn();
    render(<MeetingEditor meeting={{ ...base, id: "b", seriesIndex: 3 }} slot={null} projects={[]} team={[]} meetings={[]} onSave={() => {}} onExtend={onExtend} onClose={() => {}} />);
    fireEvent.click(screen.getByRole("button", { name: "Add more meetings" }));
    expect(onExtend).toHaveBeenCalled();
  });
});
