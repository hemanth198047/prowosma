import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const toastShow = vi.fn();
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: toastShow }) }));
vi.mock("../../api/accounting", () => ({ getAccounts: vi.fn() }));
vi.mock("../../api/hr", () => ({
  adoptStatCatalogue: vi.fn(), getAnnualStatement: vi.fn(), getPayComponents: vi.fn(), getPaySettings: vi.fn(), getStatCatalogue: vi.fn(), getStatKinds: vi.fn(),
  getStatProfiles: vi.fn(), listEmployees: vi.fn(), getStatReport: vi.fn(), previewBonus: vi.fn(), previewGratuity: vi.fn(), savePayComponent: vi.fn(), savePaySettings: vi.fn(), saveStatProfile: vi.fn(),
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
  });

  it("shows an employee with no profile and saves the chosen scheme membership", async () => {
    render(<StatutorySection />);
    expect(await screen.findByText(/Asha Rao \(no profile\)/)).toBeInTheDocument();
    fireEvent.click(screen.getByLabelText("EPF member Asha"));
    fireEvent.click(screen.getByRole("button", { name: "Save profile Asha" }));
    await waitFor(() => expect(hr.saveStatProfile).toHaveBeenCalledWith("e1", { epfMember: true, esiMember: false, ptJurisdiction: "", taxRegime: "NONE" }));
    expect(toastShow).toHaveBeenCalledWith("Profile saved.", "success");
  });

  it("shows the server's refusal when a profile can't be saved", async () => {
    hr.saveStatProfile.mockRejectedValue({ response: { data: { message: "State all four choices." } } });
    render(<StatutorySection />);
    fireEvent.click(await screen.findByRole("button", { name: "Save profile Asha" }));
    await waitFor(() => expect(toastShow).toHaveBeenCalledWith("State all four choices.", "error"));
  });
});
