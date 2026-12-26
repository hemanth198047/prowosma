import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  hrStatus: vi.fn(), listEmployees: vi.fn(), getHrDepartments: vi.fn(), getHrDesignations: vi.fn(), createEmployee: vi.fn(), getEmployee: vi.fn(),
  getEmployeeHistory: vi.fn(), updateEmployee: vi.fn(), confirmEmployee: vi.fn(), terminateEmployee: vi.fn(), getHrOrgChart: vi.fn(), saveHrDepartment: vi.fn(), saveHrDesignation: vi.fn(), getEmployeeChecklists: vi.fn(), getEmployeeDocuments: vi.fn(), getAssetsHeld: vi.fn().mockResolvedValue([]), getPaySettlement: vi.fn().mockRejectedValue({ response: { status: 403 } }), getAssets: vi.fn().mockResolvedValue([]), getAssetsUnreturned: vi.fn().mockResolvedValue([]), uploadEmployeeDocument: vi.fn(), downloadEmployeeDocument: vi.fn(), deleteEmployeeDocument: vi.fn(), getChecklistTemplates: vi.fn(), getDisciplinary: vi.fn(), startChecklist: vi.fn(), cancelChecklist: vi.fn(), completeTask: vi.fn(), reopenTask: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);

import HrLayout from "../../../pages/hr/HrLayout";
import DirectoryView from "../../../pages/hr/DirectoryView";
import EmployeeView from "../../../pages/hr/EmployeeView";
import SetupView from "../../../pages/hr/SetupView";
import OrgChartView, { buildTree } from "../../../pages/hr/OrgChartView";

const PERSON = { id: "e1", employeeNumber: "EMP-0001", name: "Asha Rao", firstName: "Asha", lastName: "Rao", workEmail: "asha@corp.test", status: "ACTIVE", designation: "Engineer", department: "Eng", manager: null, managerId: null, employmentType: "FULL_TIME", joinDate: "2026-01-05", tier: "DIRECTORY" };

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/hr" element={<HrLayout />}>
          <Route index element={<DirectoryView />} />
          <Route path="employees/:id" element={<EmployeeView />} />
          <Route path="org-chart" element={<OrgChartView />} />
          <Route path="setup" element={<SetupView />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: "e1" });
  api.listEmployees.mockResolvedValue({ items: [PERSON], total: 1, page: 0, size: 25 });
  api.getHrDepartments.mockResolvedValue([{ id: "d1", name: "Eng", active: true, employeeCount: 1 }]);
  api.getHrDesignations.mockResolvedValue([{ id: "g1", title: "Engineer", active: true }]);
  api.getEmployee.mockResolvedValue(PERSON);
  api.getEmployeeHistory.mockResolvedValue([]);
  api.getEmployeeDocuments.mockRejectedValue({ response: { status: 404 } });
  api.getEmployeeChecklists.mockResolvedValue([]);
  api.getChecklistTemplates.mockResolvedValue([]); api.getDisciplinary.mockResolvedValue([]);
});

describe("HR layout", () => {
  it("says plainly when the module is off or access is denied", async () => {
    api.hrStatus.mockResolvedValueOnce({ enabled: false });
    app("/hr"); expect(await screen.findByText("HR isn't turned on")).toBeTruthy();
  });
  it("shows the denial reason", async () => {
    api.hrStatus.mockResolvedValueOnce({ enabled: true, allowed: false, reason: "You aren't a member of this workspace." });
    app("/hr"); expect(await screen.findByText("You aren't a member of this workspace.")).toBeTruthy();
  });
  it("shows the setup tab only to administrators", async () => {
    app("/hr"); expect(await screen.findByText("Departments and designations")).toBeTruthy();
  });
  it("hides the setup tab and the add button from everyone else", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1" });
    app("/hr"); await screen.findByText("Asha Rao");
    expect(screen.queryByText("Departments and designations")).toBeNull();
    expect(screen.queryByText("Add employee")).toBeNull();
  });
});

describe("Directory", () => {
  it("lists people and searches on the server", async () => {
    app("/hr"); expect(await screen.findByText("Asha Rao")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Search people"), { target: { value: "ash" } });
    await waitFor(() => expect(api.listEmployees).toHaveBeenLastCalledWith(expect.objectContaining({ q: "ash", page: 0 })));
  });
  it("adds an employee, sending only the fields that were filled", async () => {
    api.createEmployee.mockResolvedValue({});
    app("/hr"); fireEvent.click(await screen.findByText("Add employee"));
    fireEvent.change(screen.getByLabelText("First name"), { target: { value: "Ravi" } });
    fireEvent.change(screen.getByLabelText("Last name"), { target: { value: "K" } });
    fireEvent.change(screen.getByLabelText("Work email"), { target: { value: "ravi@corp.test" } });
    fireEvent.change(screen.getByLabelText("Join date"), { target: { value: "2026-02-01" } });
    fireEvent.click(screen.getByText("Save employee"));
    await waitFor(() => expect(api.createEmployee).toHaveBeenCalledWith({ firstName: "Ravi", lastName: "K", workEmail: "ravi@corp.test", joinDate: "2026-02-01", employmentType: "FULL_TIME" }));
  });
  it("shows the server's reason when adding fails", async () => {
    api.createEmployee.mockRejectedValue({ response: { data: { message: "Someone with that work email is already on record." } } });
    app("/hr"); fireEvent.click(await screen.findByText("Add employee"));
    for (const [l, v] of [["First name", "A"], ["Last name", "B"], ["Work email", "a@b.co"], ["Join date", "2026-02-01"]]) fireEvent.change(screen.getByLabelText(l), { target: { value: v } });
    fireEvent.click(screen.getByText("Save employee"));
    expect(await screen.findByText("Someone with that work email is already on record.")).toBeTruthy();
  });
  it("offers a retry when the directory can't load", async () => {
    api.listEmployees.mockRejectedValueOnce(new Error("down"));
    app("/hr"); expect(await screen.findByText("Couldn't load the directory.")).toBeTruthy();
    fireEvent.click(screen.getByText("Retry")); expect(await screen.findByText("Asha Rao")).toBeTruthy();
  });
});

describe("Employee profile", () => {
  it("shows only the directory fields when the server sent no personal ones, and no history", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "other" });
    api.getEmployeeHistory.mockRejectedValue({ response: { status: 403 } });
    app("/hr/employees/e1"); expect(await screen.findByText("EMP-0001")).toBeTruthy();
    expect(screen.queryByText("Date of birth")).toBeNull();
    expect(screen.queryByText("National ID")).toBeNull();
    expect(screen.queryByText("History")).toBeNull();
    expect(screen.queryByText("Edit")).toBeNull();
    expect(screen.queryByText("Edit my contact details")).toBeNull();
  });
  it("lets an employee edit only contact details and sends only what changed", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1" });
    api.getEmployee.mockResolvedValue({ ...PERSON, dateOfBirth: "1990-04-02", address: "Old", personalPhone: "", tier: "FULL", nationalId: "X" });
    api.updateEmployee.mockResolvedValue({ ...PERSON, address: "New", tier: "FULL" });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByText("Edit my contact details"));
    expect(screen.queryByLabelText("First name")).toBeNull();
    expect(screen.queryByLabelText("Date of birth")).toBeNull();
    fireEvent.change(screen.getByLabelText("Address"), { target: { value: "New" } });
    fireEvent.click(screen.getByText("Save"));
    await waitFor(() => expect(api.updateEmployee).toHaveBeenCalledWith("e1", { address: "New" }));
  });
  it("lets HR confirm someone on probation", async () => {
    api.getEmployee.mockResolvedValue({ ...PERSON, status: "PROBATION", probationEndDate: "2026-07-05" });
    api.confirmEmployee.mockResolvedValue({ ...PERSON, status: "ACTIVE" });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByText("Confirm employment"));
    await waitFor(() => expect(api.confirmEmployee).toHaveBeenCalledWith("e1"));
    await waitFor(() => expect(screen.queryByText("Confirm employment")).toBeNull());
  });
  it("shows why an exit was refused", async () => {
    api.terminateEmployee.mockRejectedValue({ response: { data: { message: "This person still has 2 direct report(s). Give them a new manager first." } } });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByText("Record exit"));
    fireEvent.change(screen.getByLabelText("Last working day"), { target: { value: "2026-06-30" } });
    fireEvent.click(screen.getAllByText("Record exit").pop());
    expect(await screen.findByText(/still has 2 direct report/)).toBeTruthy();
  });
  it("starts the chosen clearance checklist together with the exit", async () => {
    api.getChecklistTemplates.mockResolvedValue([{ id: "t1", name: "Standard exit", kind: "OFFBOARDING", active: true }, { id: "t2", name: "Welcome", kind: "ONBOARDING", active: true }]);
    api.terminateEmployee.mockResolvedValue({ ...PERSON, status: "TERMINATED", checklist: { id: "c1" } });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByText("Record exit"));
    await screen.findByText("Start clearance checklist");
    expect([...screen.getByLabelText("Start clearance checklist").querySelectorAll("option")].map((o) => o.textContent)).toEqual(["None", "Standard exit"]);
    fireEvent.change(screen.getByLabelText("Last working day"), { target: { value: "2026-06-30" } });
    fireEvent.change(screen.getByLabelText("Start clearance checklist"), { target: { value: "t1" } });
    fireEvent.click(screen.getAllByText("Record exit").pop());
    await waitFor(() => expect(api.terminateEmployee).toHaveBeenCalledWith("e1", { exitDate: "2026-06-30", reason: "", offboardingTemplateId: "t1" }));
  });
  it("offers only standing disciplinary records as the ground for leaving and sends the one chosen", async () => {
    api.getDisciplinary.mockResolvedValue([{ id: "d1", type: "FINAL_WARNING", status: "ISSUED", incidentDate: "2026-03-10" }, { id: "d2", type: "WRITTEN_WARNING", status: "DRAFT", incidentDate: "2026-02-01" }, { id: "d3", type: "VERBAL_WARNING", status: "WITHDRAWN", incidentDate: "2026-01-01" }]);
    api.terminateEmployee.mockResolvedValue({ ...PERSON, status: "TERMINATED" });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByText("Record exit"));
    const sel = await screen.findByLabelText("Disciplinary record this follows from (optional)");
    expect([...sel.querySelectorAll("option")].map((o) => o.textContent)).toEqual(["None", "final warning for the incident on 2026-03-10"]);
    fireEvent.change(screen.getByLabelText("Last working day"), { target: { value: "2026-06-30" } });
    fireEvent.change(sel, { target: { value: "d1" } });
    fireEvent.click(screen.getAllByText("Record exit").pop());
    await waitFor(() => expect(api.terminateEmployee).toHaveBeenCalledWith("e1", { exitDate: "2026-06-30", reason: "", disciplinaryId: "d1" }));
  });
  it("says plainly when the person can't be found", async () => {
    api.getEmployee.mockRejectedValue({ response: { status: 404 } });
    app("/hr/employees/zzz"); expect(await screen.findByText(/doesn't exist, or you don't have access/)).toBeTruthy();
  });
  it("shows which personal fields changed, never their values", async () => {
    api.getEmployeeHistory.mockResolvedValue([{ id: "h1", type: "PROFILE_UPDATED", effectiveDate: "2026-03-01", fields: ["nationalId", "address"] }]);
    app("/hr/employees/e1"); expect(await screen.findByText("Changed: national ID, address")).toBeTruthy();
  });
});

describe("Setup and org chart", () => {
  it("adds a department", async () => {
    api.saveHrDepartment.mockResolvedValue({});
    app("/hr/setup"); fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Finance" } });
    fireEvent.click(screen.getByText("Add department"));
    await waitFor(() => expect(api.saveHrDepartment).toHaveBeenCalledWith(null, { name: "Finance", parentId: null }));
  });
  it("tells non-administrators the setup is not theirs", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false });
    render(<MemoryRouter initialEntries={["/x"]}><Routes><Route path="/x" element={<SetupViewAsEmployee />} /></Routes></MemoryRouter>);
    expect(screen.getByText("Only HR administrators can change this.")).toBeTruthy();
  });
  it("draws the reporting tree and survives bad data without looping", async () => {
    api.getHrOrgChart.mockResolvedValue({ truncated: false, nodes: [
      { id: "a", name: "Boss", title: "CEO", managerId: null }, { id: "b", name: "Mid", title: "Lead", managerId: "a" }, { id: "c", name: "Dev", managerId: "b" },
      { id: "x", name: "Loopy", managerId: "y" }, { id: "y", name: "Loopy2", managerId: "x" }, { id: "s", name: "Self", managerId: "s" },
    ] });
    app("/hr/org-chart"); expect(await screen.findByText("Boss")).toBeTruthy();
    expect(screen.getByText("Dev")).toBeTruthy(); expect(screen.getByText("Self")).toBeTruthy();
  });
  it("puts a person whose manager is missing at the top", () => {
    const t = buildTree([{ id: "a", managerId: "gone" }, { id: "b", managerId: "a" }]);
    expect(t.roots.map((r) => r.id)).toEqual(["a"]); expect(t.kids.get("a").map((r) => r.id)).toEqual(["b"]);
  });
});

import { Outlet } from "react-router-dom";
function SetupViewAsEmployee() {
  return <Routes><Route element={<OutletWith admin={false} />}><Route index element={<SetupView />} /></Route></Routes>;
}
function OutletWith({ admin }) { return <Outlet context={{ admin }} />; }
