import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getBenefitPlans: vi.fn(), saveBenefitPlan: vi.fn(), enrolBenefit: vi.fn(), endBenefit: vi.fn(), getBenefitEnrolments: vi.fn(), getBenefitRoster: vi.fn(), getBenefitRenewals: vi.fn(), fileBenefitClaim: vi.fn(), getBenefitClaims: vi.fn(), setBenefitClaimStatus: vi.fn() }));
const outlet = vi.hoisted(() => ({ admin: false }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("react-router-dom", async (orig) => ({ ...(await orig()), useOutletContext: () => ({ admin: outlet.admin }) }));
import BenefitsView from "../../../pages/hr/BenefitsView";

const PLAN = (o) => ({ id: "p1", name: "Family health", type: "HEALTH_INSURANCE", provider: "Acme", currency: "INR", coverageAmount: "500000.00", employeeMonthlyCost: "250.50", allowDependants: true, maxDependants: 2, eligible: true, windowOpen: true, enrolmentId: null, active: true, ...o });
const ENROL = { id: "e1", planId: "p1", plan: "Family health", type: "HEALTH_INSURANCE", status: "ACTIVE", startDate: "2026-12-01", dependants: [{ name: "Kid", relationship: "child" }] };

describe("BenefitsView", () => {
  beforeEach(() => {
    vi.clearAllMocks(); outlet.admin = false;
    api.getBenefitPlans.mockResolvedValue([PLAN()]);
    api.getBenefitEnrolments.mockResolvedValue([]);
    api.getBenefitClaims.mockResolvedValue([]);
    api.getBenefitRenewals.mockResolvedValue([]);
  });

  it("enrols me with the dependants I added", async () => {
    api.enrolBenefit.mockResolvedValue({});
    render(<BenefitsView />);
    fireEvent.click(await screen.findByText("Add a dependant"));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Kid" } });
    fireEvent.change(screen.getByLabelText("Relationship"), { target: { value: "child" } });
    fireEvent.click(screen.getByText("Enrol"));
    await waitFor(() => expect(api.enrolBenefit).toHaveBeenCalledWith("p1", { dependants: [{ name: "Kid", relationship: "child", dateOfBirth: undefined }] }));
  });

  it("explains why I can't enrol instead of offering the button", async () => {
    api.getBenefitPlans.mockResolvedValue([PLAN({ eligible: false, reason: "You become eligible after 6 months of service." })]);
    render(<BenefitsView />);
    expect(await screen.findByText(/eligible after 6 months/)).toBeTruthy();
    expect(screen.queryByText("Enrol")).toBeNull();
  });

  it("shows when enrolment is closed and when I am already enrolled", async () => {
    api.getBenefitPlans.mockResolvedValue([PLAN({ windowOpen: false }), PLAN({ id: "p2", name: "Life", enrolmentId: "e1" })]);
    render(<BenefitsView />);
    expect(await screen.findByText(/Enrolment is not open right now/)).toBeTruthy();
    expect(screen.getByText("You are enrolled.")).toBeTruthy();
  });

  it("lets me file a claim for a covered dependant and end my cover", async () => {
    api.getBenefitEnrolments.mockResolvedValue([ENROL]);
    api.fileBenefitClaim.mockResolvedValue({});
    api.endBenefit.mockResolvedValue({});
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<BenefitsView />);
    fireEvent.change(await screen.findByLabelText("Plan"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("For"), { target: { value: "Kid" } });
    fireEvent.change(screen.getByLabelText("Date it happened"), { target: { value: "2026-12-10" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "1500.75" } });
    fireEvent.change(screen.getByLabelText("What happened"), { target: { value: "Hospital" } });
    fireEvent.click(screen.getByText("Send claim"));
    await waitFor(() => expect(api.fileBenefitClaim).toHaveBeenCalledWith({ enrolmentId: "e1", claimant: "Kid", incidentDate: "2026-12-10", amount: "1500.75", description: "Hospital" }));
    fireEvent.click(screen.getByText("End cover"));
    await waitFor(() => expect(api.endBenefit).toHaveBeenCalledWith("e1"));
  });

  it("does not offer claims for a plan that isn't insurance", async () => {
    api.getBenefitEnrolments.mockResolvedValue([{ ...ENROL, type: "MEAL", plan: "Meal card" }]);
    render(<BenefitsView />);
    await screen.findByText(/Meal card since/);
    expect(screen.queryByText("Make an insurance claim")).toBeNull();
  });

  it("gives HR the roster and the claim actions, and ordinary people neither", async () => {
    render(<BenefitsView />);
    await screen.findByText("Family health");
    expect(screen.queryByText("Claims from employees")).toBeNull();
    expect(api.getBenefitRenewals).not.toHaveBeenCalled();
  });

  it("shows HR the roster cost and moves a claim forward", async () => {
    outlet.admin = true;
    api.getBenefitPlans.mockResolvedValue([PLAN({ enrolled: 2, policyNumber: "POL-77", renewalDate: "2027-01-10" })]);
    api.getBenefitRoster.mockResolvedValue({ plan: "Family health", currency: "INR", enrolled: 2, coveredLives: 3, monthlyEmployerCost: "2469.00", monthlyEmployeeContribution: "501.00", rows: [{ employeeNumber: "EMP-0001", employee: "Me T", startDate: "2026-12-01", dependants: ["Kid (child)"] }] });
    api.getBenefitClaims.mockImplementation(async (scope) => (scope === "all" ? [{ id: "k1", employee: "Me T", plan: "Family health", claimant: "Kid", amount: "1500.75", status: "SUBMITTED" }] : []));
    api.getBenefitRenewals.mockResolvedValue([{ id: "p1", name: "Family health", renewalDate: "2027-01-10", daysLeft: 16 }]);
    api.setBenefitClaimStatus.mockResolvedValue({});
    render(<BenefitsView />);
    fireEvent.click(await screen.findByText("Roster and cost"));
    expect(await screen.findByText(/Company cost 2469.00 INR a month/)).toBeTruthy();
    expect(screen.getByText(/16 days/)).toBeTruthy();
    fireEvent.click(screen.getByText("with insurer"));
    await waitFor(() => expect(api.setBenefitClaimStatus).toHaveBeenCalledWith("k1", { status: "WITH_INSURER" }));
  });

  it("says it couldn't load rather than showing an empty page", async () => {
    api.getBenefitPlans.mockRejectedValue(new Error("down"));
    render(<BenefitsView />);
    expect(await screen.findByText(/Couldn't load benefits/)).toBeTruthy();
  });
});
