import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getHeadcountPlans: vi.fn(), getRecognitions: vi.fn(), getTeams: vi.fn(), giveRecognition: vi.fn(), listEmployees: vi.fn(), saveTeam: vi.fn(), setHeadcountPlan: vi.fn(), setTeamMember: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
let admin = true;
vi.mock("react-router-dom", () => ({ useOutletContext: () => ({ admin }) }));
import PeopleView from "../../../pages/hr/PeopleView";

const TEAMS = [{ id: "t1", name: "Launch squad", description: "Cross-department", lead: "Asha T", members: [{ id: "e1", name: "Asha T" }, { id: "e2", name: "Bo T" }], mine: true }];
beforeEach(() => {
  admin = true;
  Object.values(api).forEach((f) => f.mockReset());
  api.getTeams.mockResolvedValue(TEAMS); api.getRecognitions.mockResolvedValue([]); api.getHeadcountPlans.mockResolvedValue([]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "e3", firstName: "Cy", lastName: "T" }] });
  api.saveTeam.mockResolvedValue({}); api.setTeamMember.mockResolvedValue({});
});

describe("HR teams", () => {
  it("shows members and lead, and lets an admin create a team and add or remove people", async () => {
    render(<PeopleView />);
    expect(await screen.findByText(/Launch squad \(you are in this team\)/)).toBeTruthy();
    expect(screen.getByText(/Lead: Asha T\./)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Ops" } });
    fireEvent.submit(screen.getByRole("form", { name: "New team" }));
    await waitFor(() => expect(api.saveTeam).toHaveBeenCalledWith(null, { name: "Ops", description: "" }));
    fireEvent.click(screen.getByRole("button", { name: "Remove Bo T from Launch squad" }));
    await waitFor(() => expect(api.setTeamMember).toHaveBeenCalledWith("t1", "e2", false));
    fireEvent.change(screen.getByLabelText("Add to Launch squad"), { target: { value: "e3" } });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    await waitFor(() => expect(api.setTeamMember).toHaveBeenCalledWith("t1", "e3", true));
  });
  it("gives a non-admin the list only", async () => {
    admin = false;
    render(<PeopleView />);
    await screen.findByText(/Launch squad/);
    expect(screen.queryByRole("form", { name: "New team" })).toBeNull();
    expect(screen.queryByRole("button", { name: /Remove/ })).toBeNull();
  });

  it("saves a department budget with its currency, and shows pay only when the server sent it", async () => {
    api.getHeadcountPlans.mockResolvedValue([
      { departmentId: "d1", department: "Eng", planned: 4, actual: 3, gap: 1, annualBudget: null, budgetCurrency: null, basicRunRate: 360000, runRateCurrency: "INR", unpricedPeople: 1 },
      { departmentId: "d2", department: "Ops", planned: null, actual: 1, gap: null },
    ]);
    api.setHeadcountPlan.mockResolvedValue({});
    render(<PeopleView />);
    expect(await screen.findByText(/360000 INR \(1 without pay set up\)/)).toBeTruthy();
    // no currency yet: nothing is sent
    fireEvent.change(screen.getByLabelText("Budget for Eng"), { target: { value: "1000000" } });
    fireEvent.blur(screen.getByLabelText("Budget for Eng"));
    expect(api.setHeadcountPlan).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Budget currency"), { target: { value: "inr" } });
    fireEvent.change(screen.getByLabelText("Budget for Eng"), { target: { value: "1000000" } });
    fireEvent.blur(screen.getByLabelText("Budget for Eng"));
    await waitFor(() => expect(api.setHeadcountPlan).toHaveBeenCalledWith({ departmentId: "d1", year: new Date().getFullYear(), plannedHeads: 4, annualBudget: "1000000", budgetCurrency: "INR" }));
    // a department with no plan yet must get its headcount first
    api.setHeadcountPlan.mockClear();
    fireEvent.change(screen.getByLabelText("Budget for Ops"), { target: { value: "5" } });
    fireEvent.blur(screen.getByLabelText("Budget for Ops"));
    expect(api.setHeadcountPlan).not.toHaveBeenCalled();
  });
});
