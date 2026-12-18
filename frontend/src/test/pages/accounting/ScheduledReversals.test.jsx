import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), listScheduledReversals: vi.fn(), cancelScheduledReversal: vi.fn(), runScheduledReversals: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import ScheduledReversalsView from "../../../pages/accounting/ScheduledReversalsView";

const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];
const ROWS = [
  { id: "s1", entryLabel: "JE-000001", entryDate: "2026-01-31", reverseOn: "2026-02-01", status: "PENDING" },
  { id: "s2", entryLabel: "JE-000002", entryDate: "2026-01-31", reverseOn: "2026-02-01", status: "FAILED", error: "That date is in a locked period." },
  { id: "s3", entryLabel: "JE-000003", entryDate: "2026-01-31", reverseOn: "2026-02-01", status: "DONE" },
];

function app(can = ALL) {
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can });
  return render(
    <MemoryRouter initialEntries={["/accounting/scheduled-reversals"]}>
      <Routes><Route path="/accounting" element={<AccountingLayout />}><Route path="scheduled-reversals" element={<ScheduledReversalsView />} /></Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.listScheduledReversals.mockResolvedValue(ROWS);
});

describe("scheduled reversals", () => {
  it("shows each status, the reason a reversal failed, and Cancel only where it can apply", async () => {
    app();
    expect(await screen.findByText("JE-000002")).toBeTruthy();
    expect(screen.getByText("That date is in a locked period.")).toBeTruthy();
    expect(screen.getByText("Waiting")).toBeTruthy();
    expect(screen.getByText("Reversed")).toBeTruthy();
    expect(screen.getAllByRole("button", { name: "Cancel" })).toHaveLength(2);   // the waiting one and the failed one, not the finished one
  });

  it("cancels a reversal", async () => {
    api.cancelScheduledReversal.mockResolvedValue({});
    app();
    fireEvent.click((await screen.findAllByRole("button", { name: "Cancel" }))[0]);
    await waitFor(() => expect(api.cancelScheduledReversal).toHaveBeenCalledWith("s1"));
  });

  it("runs what is due on request", async () => {
    api.runScheduledReversals.mockResolvedValue({ done: 1, failed: 0 });
    app();
    fireEvent.click(await screen.findByRole("button", { name: "Run due reversals now" }));
    await waitFor(() => expect(api.runScheduledReversals).toHaveBeenCalledTimes(1));
  });

  it("hides the actions from a read-only user", async () => {
    app(["READ"]);
    await screen.findByText("JE-000001");
    expect(screen.queryByRole("button", { name: "Cancel" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Run due reversals now" })).toBeNull();
  });

  it("says so when the list can't load", async () => {
    api.listScheduledReversals.mockRejectedValue(new Error("x"));
    app();
    expect(await screen.findByText("Couldn't load scheduled reversals.")).toBeTruthy();
  });
});
