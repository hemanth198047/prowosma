import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi, beforeEach } from "vitest";
import FilingRegister from "../../pages/hr/FilingRegister";
import * as hr from "../../api/hr";

vi.mock("../../api/hr");
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

describe("FilingRegister", () => {
  beforeEach(() => {
    hr.getFilings.mockResolvedValue([{ id: "f1", returnType: "EPF ECR", period: "2025-03", dueDate: "2025-04-15", amount: "100.00", status: "PENDING", overdue: true, proofs: [] }]);
    hr.getDeclarationReminders.mockResolvedValue([{ declarationId: "d1", message: "A Rent declaration for 2026-27 has no proof yet." }]);
    hr.getPaySettings.mockResolvedValue({ declarationProofRequired: false, declarationLockedYears: ["2024-25"] });
    hr.savePaySettings.mockResolvedValue({ declarationProofRequired: true, declarationLockedYears: ["2024-25"] });
    hr.markFilingFiled.mockResolvedValue({});
  });
  it("shows filings as overdue, records them as filed and lists reminders", async () => {
    render(<FilingRegister />);
    expect(await screen.findByText(/2025-04-15 \(overdue\)/)).toBeInTheDocument();
    expect(screen.getByText(/has no proof yet/)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/Challan number for EPF ECR/), { target: { value: "CH-1" } });
    fireEvent.click(screen.getByRole("button", { name: "Record as filed" }));
    await waitFor(() => expect(hr.markFilingFiled).toHaveBeenCalledWith("f1", { challanNumber: "CH-1" }));
  });
  it("saves the proof-required switch and closed years", async () => {
    render(<FilingRegister />);
    fireEvent.click(await screen.findByLabelText(/A proof is needed/));
    await waitFor(() => expect(hr.savePaySettings).toHaveBeenCalledWith({ declarationProofRequired: true }));
    fireEvent.click(screen.getByRole("button", { name: "Save closed years" }));
    await waitFor(() => expect(hr.savePaySettings).toHaveBeenCalledWith({ declarationLockedYears: ["2024-25"] }));
  });
});
