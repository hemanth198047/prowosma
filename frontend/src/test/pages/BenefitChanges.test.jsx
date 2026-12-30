import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ addBenefitTaxRule: vi.fn(), benefitChangeAction: vi.fn(), endBenefitTaxRule: vi.fn(), getBenefitChanges: vi.fn(), getBenefitEnrolments: vi.fn(), getBenefitPlans: vi.fn(), getBenefitTaxRules: vi.fn(), listEmployees: vi.fn(), previewBenefitChange: vi.fn(), requestBenefitChange: vi.fn() }));
vi.mock("../../api/hr", () => api);
import BenefitChangesSection from "../../pages/hr/BenefitChangesSection";

const change = (o) => ({ id: "c1", employeeName: "Sam T", planName: "Health", kind: "ENROL", date: "2025-03-11", status: "PENDING_APPROVAL", catchUp: [{ month: "2025-03", employeeDelta: "210.00", employerDelta: "420.00" }], ...o });
beforeEach(() => {
  vi.clearAllMocks();
  api.getBenefitChanges.mockResolvedValue([change()]); api.getBenefitTaxRules.mockResolvedValue([]); api.getBenefitPlans.mockResolvedValue([{ id: "p1", name: "Health" }]);
  api.getBenefitEnrolments.mockResolvedValue([{ id: "e1", status: "ACTIVE", employee: "Sam T", plan: "Health", startDate: "2025-01-01" }]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "emp1", firstName: "Sam", lastName: "T" }] });
});

describe("Back-dated benefit changes", () => {
  it("lists a waiting change with its catch-up and lets it be cancelled", async () => {
    api.benefitChangeAction.mockResolvedValue({});
    render(<BenefitChangesSection />);
    expect(await screen.findByText("Sam T", { selector: "td" })).toBeTruthy();
    expect(screen.getByText(/2025-03: employee \+210.00, company \+420.00/)).toBeTruthy();
    fireEvent.click(screen.getByText("Cancel"));
    await waitFor(() => expect(api.benefitChangeAction).toHaveBeenCalledWith("c1", "cancel"));
    expect(await screen.findByText("Cancelled.")).toBeTruthy();
  });
  it("shows what a change would correct before it is sent, and a refund as negative", async () => {
    api.previewBenefitChange.mockResolvedValue({ catchUp: [{ month: "2025-03", basis: "2025-03: 31 of 31 days charged, 10 now covered", employeeDelta: "-210.00", employerDelta: "-420.00" }] });
    render(<BenefitChangesSection />);
    await screen.findByText("Sam T", { selector: "td" });
    fireEvent.change(screen.getByLabelText("Change kind"), { target: { value: "END" } });
    fireEvent.change(screen.getByLabelText("Cover to end"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Change date"), { target: { value: "2025-03-10" } });
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Left on the 10th" } });
    fireEvent.click(screen.getByText("Check"));
    expect(await screen.findByText(/employee -210.00, company -420.00/)).toBeTruthy();
    expect(api.previewBenefitChange).toHaveBeenCalledWith({ kind: "END", date: "2025-03-10", reason: "Left on the 10th", enrolmentId: "e1" });
  });
  it("offers cancelling cover that started by mistake, without asking for a date", async () => {
    api.previewBenefitChange.mockResolvedValue({ catchUp: [] });
    render(<BenefitChangesSection />);
    await screen.findByText("Sam T", { selector: "td" });
    fireEvent.change(screen.getByLabelText("Change kind"), { target: { value: "CANCEL" } });
    fireEvent.change(screen.getByLabelText("Cover to end"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Enrolled by mistake" } });
    expect(screen.queryByLabelText("Change date")).toBeNull();
    fireEvent.click(screen.getByText("Check"));
    await waitFor(() => expect(api.previewBenefitChange).toHaveBeenCalledWith({ kind: "CANCEL", date: "", reason: "Enrolled by mistake", enrolmentId: "e1" }));
  });
  it("sends the request and shows the server's refusal in words", async () => {
    api.requestBenefitChange.mockRejectedValueOnce({ response: { data: { message: "A back-dated benefit change needs a second administrator." } } }).mockResolvedValueOnce({});
    render(<BenefitChangesSection />);
    await screen.findByText("Sam T", { selector: "td" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "emp1" } });
    fireEvent.change(screen.getByLabelText("Plan"), { target: { value: "p1" } });
    fireEvent.change(screen.getByLabelText("Change date"), { target: { value: "2025-03-11" } });
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Missed form" } });
    fireEvent.click(screen.getByText("Send for approval"));
    expect(await screen.findByText(/needs a second administrator/)).toBeTruthy();
    expect(api.requestBenefitChange).toHaveBeenCalledWith({ kind: "ENROL", date: "2025-03-11", reason: "Missed form", employeeId: "emp1", planId: "p1" });
    fireEvent.click(screen.getByText("Send for approval"));
    expect(await screen.findByText("Sent to a second administrator.")).toBeTruthy();
  });
  it("retries a change that was approved but not finished", async () => {
    api.getBenefitChanges.mockResolvedValue([change({ status: "APPLYING", applyError: "There is no open payroll month to put the catch-up in yet." })]);
    api.benefitChangeAction.mockResolvedValue({});
    render(<BenefitChangesSection />);
    expect(await screen.findByText(/no open payroll month/)).toBeTruthy();
    fireEvent.click(screen.getByText("Retry"));
    await waitFor(() => expect(api.benefitChangeAction).toHaveBeenCalledWith("c1", "retry"));
  });
});

describe("Benefit tax rules", () => {
  it("says nothing is assumed, lists rules with their source and sign-off, and adds one with every required field", async () => {
    api.getBenefitTaxRules.mockResolvedValue([{ id: "t1", benefitType: "HEALTH_INSURANCE", treatment: "PARTLY_EXEMPT", exemptMonthlyAmount: "5000.00", effectiveFrom: "2025-03-01", effectiveTo: null, sourceUrl: "https://example.gov.in/x", verifiedOn: "2025-01-01", signedOffBy: "A. Accountant", signedOffRole: "CHARTERED_ACCOUNTANT" }]);
    api.addBenefitTaxRule.mockResolvedValue({});
    render(<BenefitChangesSection />);
    expect(await screen.findByText(/Nothing is assumed/)).toBeTruthy();
    expect(screen.getByText(/exempt 5000.00 a month/)).toBeTruthy();
    expect(screen.getByText(/A. Accountant \(chartered accountant\)/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Rule first day"), { target: { value: "2026-04-01" } });
    fireEvent.change(screen.getByLabelText("Official source"), { target: { value: "https://example.gov.in/y" } });
    fireEvent.change(screen.getByLabelText("Date checked"), { target: { value: "2026-03-01" } });
    fireEvent.change(screen.getByLabelText("Signed off by"), { target: { value: "P. Payroll" } });
    fireEvent.click(screen.getByText("Add rule"));
    await waitFor(() => expect(api.addBenefitTaxRule).toHaveBeenCalledWith({ benefitType: "HEALTH_INSURANCE", treatment: "TAXABLE", effectiveFrom: "2026-04-01", sourceUrl: "https://example.gov.in/y", verifiedOn: "2026-03-01", signedOffBy: "P. Payroll", signedOffRole: "CHARTERED_ACCOUNTANT" }));
  });
});
