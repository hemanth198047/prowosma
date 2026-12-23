import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, act } from "@testing-library/react";
import { RoleContext } from "../../context/RoleContext";

const getEditorTimer = vi.fn();
vi.mock("../../api/workSessions", () => ({ getEditorTimer: (...a) => getEditorTimer(...a), getMyWork: vi.fn().mockResolvedValue({ data: { running: null, todayMinutes: 0 } }), startWork: vi.fn(), stopWork: vi.fn() }));

import EditorWorkTimer, { clockText } from "../../components/EditorWorkTimer";

const wrap = (role) => render(<RoleContext.Provider value={{ role }}><EditorWorkTimer /></RoleContext.Provider>);

describe("EditorWorkTimer", () => {
  beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true }); getEditorTimer.mockReset(); });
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
});
