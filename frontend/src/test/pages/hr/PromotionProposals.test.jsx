import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getPayGrades: vi.fn(() => Promise.resolve([{ id: "g1", name: "G1", minBasic: "20000", maxBasic: "40000", active: true }])), getPromotionProposals: vi.fn(), approvePromotionProposal: vi.fn(), rejectPromotionProposal: vi.fn(), withdrawPromotionProposal: vi.fn(), applyDuePromotions: vi.fn(), getEmployeePromotions: vi.fn(), getHrDepartments: vi.fn(), getHrDesignations: vi.fn(), proposePromotion: vi.fn(), recordPromotion: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import PromotionProposalsSection from "../../../pages/hr/PromotionProposalsSection";
import PromotionsSection from "../../../pages/hr/PromotionsSection";

const P = (o) => ({ id: "p1", employee: "Asha", kind: "PROMOTION", effectiveDate: "2027-01-01", toDesignation: "Senior Engineer", reason: "Strong year", status: "PROPOSED", proposedBy: "boss@x.test", ...o });

describe("PromotionProposalsSection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getPromotionProposals.mockResolvedValue([P()]); });

  it("approves with a note and a new basic from a month", async () => {
    api.approvePromotionProposal.mockResolvedValue({});
    render(<PromotionProposalsSection admin />);
    fireEvent.change(await screen.findByLabelText("Note for p1"), { target: { value: "Agreed" } });
    fireEvent.change(screen.getByLabelText("New basic for p1"), { target: { value: "36000.00" } });
    fireEvent.change(screen.getByLabelText("Pay month for p1"), { target: { value: "2027-02" } });
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.approvePromotionProposal).toHaveBeenCalledWith("p1", { note: "Agreed", newMonthlyBasic: "36000.00", payEffectiveMonth: "2027-02" }));
  });

  it("sends a chosen grade and the reason for a basic outside it", async () => {
    api.approvePromotionProposal.mockResolvedValue({});
    render(<PromotionProposalsSection admin />);
    fireEvent.change(await screen.findByLabelText("New basic for p1"), { target: { value: "60000.00" } });
    fireEvent.change(screen.getByLabelText("Pay month for p1"), { target: { value: "2027-02" } });
    fireEvent.change(await screen.findByLabelText("Pay grade for p1"), { target: { value: "g1" } });
    fireEvent.change(screen.getByLabelText("Reason if outside the grade for p1"), { target: { value: "Two levels" } });
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.approvePromotionProposal).toHaveBeenCalledWith("p1", { newMonthlyBasic: "60000.00", payEffectiveMonth: "2027-02", payGradeId: "g1", gradeException: "Two levels" }));
  });

  it("approves without pay when no basic is typed", async () => {
    api.approvePromotionProposal.mockResolvedValue({});
    render(<PromotionProposalsSection admin />);
    fireEvent.click(await screen.findByText("Approve"));
    await waitFor(() => expect(api.approvePromotionProposal).toHaveBeenCalledWith("p1", { note: undefined }));
  });

  it("declines with the written reason", async () => {
    api.rejectPromotionProposal.mockResolvedValue({});
    render(<PromotionProposalsSection admin />);
    fireEvent.change(await screen.findByLabelText("Note for p1"), { target: { value: "Not yet" } });
    fireEvent.click(screen.getByText("Decline"));
    await waitFor(() => expect(api.rejectPromotionProposal).toHaveBeenCalledWith("p1", "Not yet"));
  });

  it("gives a manager only a withdraw button, never a decision", async () => {
    api.withdrawPromotionProposal.mockResolvedValue({});
    render(<PromotionProposalsSection admin={false} />);
    expect(await screen.findByText("Asha")).toBeTruthy();
    expect(screen.queryByText("Approve")).toBeNull();
    fireEvent.click(screen.getByLabelText("Withdraw p1"));
    await waitFor(() => expect(api.withdrawPromotionProposal).toHaveBeenCalledWith("p1"));
  });

  it("shows outcomes, a failure reason and the pay note, and lets HR apply what is due", async () => {
    api.getPromotionProposals.mockResolvedValue([P({ id: "a", status: "APPROVED" }), P({ id: "b", status: "FAILED", failure: "This employee has left." }), P({ id: "c", status: "APPLIED", hasPayRevision: true, payNote: "New pay applied from 2027-02." })]);
    api.applyDuePromotions.mockResolvedValue({ applied: 1, failed: 0 });
    render(<PromotionProposalsSection admin />);
    expect(await screen.findByText(/This employee has left\./)).toBeTruthy();
    expect(screen.getByText(/New pay applied from 2027-02\./)).toBeTruthy();
    fireEvent.click(screen.getByText("Apply changes that are due"));
    await waitFor(() => expect(api.applyDuePromotions).toHaveBeenCalled());
  });

  it("shows nothing when there are no proposals", async () => {
    api.getPromotionProposals.mockResolvedValue([]);
    const { container } = render(<PromotionProposalsSection admin />);
    await waitFor(() => expect(api.getPromotionProposals).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
});

describe("PromotionsSection propose form", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.getEmployeePromotions.mockResolvedValue([]);
    api.getHrDepartments.mockResolvedValue([{ id: "d1", name: "Eng", active: true }]);
    api.getHrDesignations.mockResolvedValue([{ id: "g1", title: "Senior Engineer", active: true }]);
  });

  it("lets someone propose a change for another person", async () => {
    api.proposePromotion.mockResolvedValue({});
    render(<PromotionsSection employeeId="e2" admin={false} own={false} />);
    fireEvent.change(await screen.findByLabelText("Proposed designation"), { target: { value: "g1" } });
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Strong year" } });
    fireEvent.click(screen.getByText("Propose for HR approval"));
    await waitFor(() => expect(api.proposePromotion).toHaveBeenCalledWith("e2", expect.objectContaining({ designationId: "g1", reason: "Strong year", effectiveDate: undefined })));
  });

  it("offers no proposal form on your own profile", async () => {
    render(<PromotionsSection employeeId="e1" admin={false} own />);
    await screen.findByText("Promotions and transfers");
    expect(screen.queryByLabelText("Propose a change")).toBeNull();
  });
});
