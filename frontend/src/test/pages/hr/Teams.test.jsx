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
});
