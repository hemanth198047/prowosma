import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const toastShow = vi.fn();
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: toastShow }) }));
vi.mock("../../api/accounting", () => ({ getAccounts: vi.fn() }));
vi.mock("../../api/hr", () => ({
  adoptStatCatalogue: vi.fn(), getAnnualStatement: vi.fn(), getPayComponents: vi.fn(), getPaySettings: vi.fn(), getStatCatalogue: vi.fn(), getStatKinds: vi.fn(),
  getStatProfiles: vi.fn(), listEmployees: vi.fn(), getStatReport: vi.fn(), previewBonus: vi.fn(), previewGratuity: vi.fn(), previewBonusRun: vi.fn(), applyBonusRun: vi.fn(), getBonusRuns: vi.fn(), voidBonusRun: vi.fn(), savePayComponent: vi.fn(), savePaySettings: vi.fn(), saveStatProfile: vi.fn(),
}));
import * as hr from "../../api/hr";
import { getAccounts } from "../../api/accounting";
import StatutorySection from "../../pages/hr/StatutorySection";

describe("StatutorySection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    hr.getPaySettings.mockResolvedValue({ epfOn: true, esiOn: false, ptOn: false, tdsOn: false });
    hr.getStatKinds.mockResolvedValue([]);
    hr.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }] });
    hr.getStatCatalogue.mockResolvedValue([]);
    hr.getPayComponents.mockResolvedValue([]);
    hr.getStatProfiles.mockResolvedValue([]);
    hr.saveStatProfile.mockResolvedValue({});
    getAccounts.mockResolvedValue([]);
    hr.getBonusRuns.mockResolvedValue([]);
  });

  it("shows an employee with no profile and saves the chosen scheme membership", async () => {
    render(<StatutorySection />);
    expect(await screen.findByText(/Asha Rao \(no profile\)/)).toBeInTheDocument();
    fireEvent.click(screen.getByLabelText("EPF member Asha"));
    fireEvent.click(screen.getByRole("button", { name: "Save profile Asha" }));
    await waitFor(() => expect(hr.saveStatProfile).toHaveBeenCalledWith("e1", { epfMember: true, esiMember: false, ptJurisdiction: "", taxRegime: "NONE", esiDisability: false, esiExemptFrom: "", esiExemptTo: "", esiExemptScope: "", esiExemptReason: "", esiExemptRef: "" }));
    expect(toastShow).toHaveBeenCalledWith("Profile saved.", "success");
  });

  it("an ESI member's exemption fields are sent with scope, reason and document reference", async () => {
    render(<StatutorySection />);
    await screen.findByText(/Asha Rao \(no profile\)/);
    fireEvent.click(screen.getByLabelText("ESI member Asha"));
    fireEvent.change(screen.getByLabelText("ESI exempt from Asha"), { target: { value: "2026-04" } });
    fireEvent.change(screen.getByLabelText("ESI exempt scope Asha"), { target: { value: "BOTH" } });
    fireEvent.change(screen.getByLabelText("ESI exempt reason Asha"), { target: { value: "Covered elsewhere" } });
    fireEvent.change(screen.getByLabelText("ESI exempt ref Asha"), { target: { value: "CERT-1" } });
    fireEvent.click(screen.getByLabelText("ESI disability Asha"));
    fireEvent.click(screen.getByRole("button", { name: "Save profile Asha" }));
    await waitFor(() => expect(hr.saveStatProfile).toHaveBeenCalledWith("e1", expect.objectContaining({ esiMember: true, esiDisability: true, esiExemptFrom: "2026-04", esiExemptScope: "BOTH", esiExemptReason: "Covered elsewhere", esiExemptRef: "CERT-1" })));
  });

  it("shows the server's refusal when a profile can't be saved", async () => {
    hr.saveStatProfile.mockRejectedValue({ response: { data: { message: "State all four choices." } } });
    render(<StatutorySection />);
    fireEvent.click(await screen.findByRole("button", { name: "Save profile Asha" }));
    await waitFor(() => expect(toastShow).toHaveBeenCalledWith("State all four choices.", "error"));
  });

  it("works out a bonus run, applies it after confirming, and can void an applied run", async () => {
    hr.previewBonusRun.mockResolvedValue({ total: "2000.00", currency: "INR", targetMonth: "2026-01", limits: "Nothing is paid until approved.", lines: [{ employeeId: "e1", employeeNumber: "E1", employeeName: "Asha", wageEarned: "20000", daysWorked: 31, workingDays: 31, eligible: true, amount: "2000.00", reason: "Higher of 10%" }] });
    hr.applyBonusRun.mockResolvedValue({ id: "r1" });
    hr.getBonusRuns.mockResolvedValue([{ id: "r1", fromMonth: "2025-12", toMonth: "2025-12", targetMonth: "2026-01", percent: "10", total: "2000.00", status: "APPLIED" }]);
    hr.voidBonusRun.mockResolvedValue({});
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<StatutorySection />);
    fireEvent.change(await screen.findByLabelText("Period from"), { target: { value: "2025-12" } });
    fireEvent.change(screen.getByLabelText("Period to"), { target: { value: "2025-12" } });
    fireEvent.change(screen.getByLabelText("Pay it in"), { target: { value: "2026-01" } });
    fireEvent.change(screen.getByLabelText("Bonus percent"), { target: { value: "10" } });
    fireEvent.click(screen.getByRole("button", { name: "Work out the run" }));
    expect(await screen.findByText(/Total 2000.00 INR/)).toBeInTheDocument();
    expect(hr.previewBonusRun).toHaveBeenCalledWith({ aboveCeiling: "EXCLUDE", fromMonth: "2025-12", toMonth: "2025-12", targetMonth: "2026-01", percent: "10" });
    fireEvent.click(screen.getByRole("button", { name: "Apply to 2026-01" }));
    await waitFor(() => expect(hr.applyBonusRun).toHaveBeenCalledTimes(1));
    fireEvent.click(await screen.findByRole("button", { name: "Void" }));
    await waitFor(() => expect(hr.voidBonusRun).toHaveBeenCalledWith("r1"));
  });

  it("shows the server's refusal for a bonus run", async () => {
    hr.previewBonusRun.mockRejectedValue({ response: { data: { message: "The bonus total is above the allocable surplus." } } });
    render(<StatutorySection />);
    for (const [l, v] of [["Period from", "2025-12"], ["Period to", "2025-12"]]) fireEvent.change(await screen.findByLabelText(l), { target: { value: v } });
    fireEvent.click(screen.getByRole("button", { name: "Work out the run" }));
    await waitFor(() => expect(toastShow).toHaveBeenCalledWith("The bonus total is above the allocable surplus.", "error"));
  });
});
