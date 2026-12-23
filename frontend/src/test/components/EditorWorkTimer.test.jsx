import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, act } from "@testing-library/react";
import { RoleContext } from "../../context/RoleContext";

const getEditorTimer = vi.fn();
const getEditorTimerRoles = vi.fn();
vi.mock("../../api/workSessions", () => ({ getEditorTimer: (...a) => getEditorTimer(...a), getEditorTimerRoles: (...a) => getEditorTimerRoles(...a), getMyWork: vi.fn().mockResolvedValue({ data: { running: null, todayMinutes: 0 } }), startWork: vi.fn(), stopWork: vi.fn() }));

import EditorWorkTimer, { clockText } from "../../components/EditorWorkTimer";

const wrap = (role) => render(<RoleContext.Provider value={{ role }}><EditorWorkTimer /></RoleContext.Provider>);

describe("EditorWorkTimer", () => {
  beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true }); getEditorTimer.mockReset(); getEditorTimerRoles.mockReset(); getEditorTimerRoles.mockResolvedValue({ data: { roles: ["EDITOR"] } }); });
  afterEach(() => vi.useRealTimers());

  it("formats hours, minutes and seconds", () => {
    expect(clockText(0)).toBe("00:00:00");
    expect(clockText((3600 + 125) * 1000)).toBe("01:02:05");
    expect(clockText(-5000)).toBe("00:00:00");
  });

  it("is never requested, and shows nothing, for anyone but an editor", async () => {
    wrap("MEMBER");
    await act(async () => {});
    expect(getEditorTimer).not.toHaveBeenCalled();
    expect(screen.queryByRole("timer")).toBeNull();
  });

  it("shows the running time from the server's own start and clock, and the project name", async () => {
    const serverNow = Date.now() + 60 * 60 * 1000;                       // the PC clock is an hour behind the server
    getEditorTimer.mockResolvedValue({ data: { mode: "PROJECT", label: "Wedding film", startedAt: new Date(serverNow - 5025000).toISOString(), serverNow: new Date(serverNow).toISOString() } });
    wrap("EDITOR");
    await act(async () => {});
    expect(screen.getByText("Wedding film")).toBeTruthy();
    expect(screen.getByTestId("editor-timer-clock").textContent).toBe("01:23:45");
  });

  it("shows nothing when the server refuses or there is no running work", async () => {
    getEditorTimer.mockRejectedValue({ response: { status: 403 } });
    wrap("EDITOR");
    await act(async () => {});
    expect(screen.queryByRole("timer")).toBeNull();
  });

  it("follows the roles the server names, not a hard-coded one", async () => {
    getEditorTimerRoles.mockResolvedValue({ data: { roles: ["EDITOR", "MEMBER"] } });
    const serverNow = Date.now();
    getEditorTimer.mockResolvedValue({ data: { mode: "CLOCK_IN", label: "Clocked in", startedAt: new Date(serverNow - 60000).toISOString(), serverNow: new Date(serverNow).toISOString() } });
    wrap("MEMBER");
    await act(async () => {});
    expect(screen.getByTestId("editor-timer-clock").textContent).toBe("00:01:00");
  });

  it("freezes the clock and says so while the person is on a break", async () => {
    const serverNow = Date.now();
    getEditorTimer.mockResolvedValue({ data: { mode: "CLOCK_IN", label: "Clocked in", onBreak: true, startedAt: new Date(serverNow - 3600000).toISOString(), pausedAt: new Date(serverNow - 1800000).toISOString(), serverNow: new Date(serverNow).toISOString() } });
    wrap("EDITOR");
    await act(async () => {});
    expect(screen.getByTestId("editor-timer-clock").textContent).toBe("00:30:00");
    expect(screen.getByText("On break")).toBeTruthy();
  });
});
