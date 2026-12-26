import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ importPayAdjustments: vi.fn() }));
vi.mock("../../api/hr", () => api);
import OneOffImport from "../../pages/hr/OneOffImport";

beforeEach(() => vi.clearAllMocks());
const fill = (v) => fireEvent.change(screen.getByLabelText("Rows"), { target: { value: v } });

describe("One-off import", () => {
  it("sends the pasted rows, reports the count and refreshes the list", async () => {
    api.importPayAdjustments.mockResolvedValue({ imported: 2 });
    const done = vi.fn();
    render(<OneOffImport onDone={done} />);
    fill("E1,2025-03,EARNING,Bonus,100.00");
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "Import one-offs" }));
    await waitFor(() => expect(api.importPayAdjustments).toHaveBeenCalledWith({ csv: "E1,2025-03,EARNING,Bonus,100.00" }));
    expect(await screen.findByText(/2 one-off\(s\) added/)).toBeTruthy();
    expect(done).toHaveBeenCalled();
  });
  it("says the rows are waiting when approval is on, instead of asking to recalculate", async () => {
    api.importPayAdjustments.mockResolvedValue({ imported: 3, pendingApproval: true });
    render(<OneOffImport onDone={vi.fn()} />);
    fill("E1,2025-03,EARNING,Bonus,100.00");
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "Import one-offs" }));
    expect(await screen.findByText(/3 one-off\(s\) added. They count once another payroll administrator approves them/)).toBeTruthy();
  });
  it("shows the server's row messages and keeps what was typed", async () => {
    api.importPayAdjustments.mockRejectedValue({ response: { data: { message: "Nothing was saved. row 2: No employee has the number 'X'." } } });
    render(<OneOffImport onDone={vi.fn()} />);
    fill("X,2025-03,EARNING,Bonus,1");
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "Import one-offs" }));
    expect(await screen.findByText(/row 2/)).toBeTruthy();
    expect(screen.getByLabelText("Rows").value).toBe("X,2025-03,EARNING,Bonus,1");
  });
});
