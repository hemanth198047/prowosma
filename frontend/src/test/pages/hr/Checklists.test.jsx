import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  hrStatus: vi.fn(), getEmployee: vi.fn(), getEmployeeHistory: vi.fn(), getEmployeeChecklists: vi.fn(), getEmployeeDocuments: vi.fn(), uploadEmployeeDocument: vi.fn(), downloadEmployeeDocument: vi.fn(), deleteEmployeeDocument: vi.fn(), getChecklistTemplates: vi.fn(), saveChecklistTemplate: vi.fn(),
  startChecklist: vi.fn(), cancelChecklist: vi.fn(), getMyTasks: vi.fn(), completeTask: vi.fn(), reopenTask: vi.fn(),
  getHrDepartments: vi.fn(), getHrDesignations: vi.fn(), listEmployees: vi.fn(), updateEmployee: vi.fn(), confirmEmployee: vi.fn(), terminateEmployee: vi.fn(),
}));
vi.mock("../../../api/hr", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = Object.assign(() => Promise.resolve([]), { mockReset() {} }))) }));
const toast = vi.hoisted(() => ({ show: vi.fn() }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => toast }));

import HrLayout from "../../../pages/hr/HrLayout";
import EmployeeView from "../../../pages/hr/EmployeeView";
import TasksView from "../../../pages/hr/TasksView";
import ChecklistSetupView from "../../../pages/hr/ChecklistSetupView";

const PERSON = { id: "e1", employeeNumber: "EMP-0001", name: "Asha Rao", firstName: "Asha", lastName: "Rao", workEmail: "a@corp.test", status: "ACTIVE", employmentType: "FULL_TIME", joinDate: "2026-01-05" };
const LIST = { id: "c1", name: "Standard onboarding", kind: "ONBOARDING", status: "OPEN", done: 1, total: 2, tasks: [
  { id: "k1", title: "Create accounts", assignee: "HR", dueDate: "2027-02-02", done: true, doneBy: "hr@corp.test", canComplete: false },
  { id: "k2", title: "Sign policies", assignee: "EMPLOYEE", dueDate: "2027-02-08", done: false, canComplete: true },
] };

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes><Route path="/hr" element={<HrLayout />}>
        <Route path="employees/:id" element={<EmployeeView />} /><Route path="tasks" element={<TasksView />} /><Route path="checklist-setup" element={<ChecklistSetupView />} />
      </Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1" });
  api.getEmployee.mockResolvedValue(PERSON);
  api.getEmployeeHistory.mockResolvedValue([]);
  for (const k of ["getHrDesignations", "getHrDepartments", "getEmployeePromotions"]) if (api[k]?.mockResolvedValue) api[k].mockResolvedValue([]);
  api.getEmployeeDocuments.mockRejectedValue({ response: { status: 404 } });
  api.getEmployeeChecklists.mockResolvedValue([LIST]);
  api.getChecklistTemplates.mockResolvedValue([{ id: "t1", name: "Standard onboarding", kind: "ONBOARDING", active: true, items: [{}, {}] }]);
});

describe("Checklists on a profile", () => {
  it("lets the owner tick their task, and locks tasks they can't do", async () => {
    api.completeTask.mockResolvedValue({});
    app("/hr/employees/e1");
    const mine = await screen.findByLabelText(/Sign policies/);
    expect(screen.getByLabelText(/Create accounts/).disabled).toBe(true);
    fireEvent.click(mine);
    await waitFor(() => expect(api.completeTask).toHaveBeenCalledWith("k2"));
  });
  it("shows no checklist section to someone with nothing to see and no admin rights", async () => {
    api.getEmployeeChecklists.mockResolvedValue([]);
    app("/hr/employees/e1"); await screen.findByText("EMP-0001");
    expect(screen.queryByText("Checklists")).toBeNull();
  });
  it("lets HR start and cancel a checklist and reopen a finished task", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: null });
    api.startChecklist.mockResolvedValue({}); api.cancelChecklist.mockResolvedValue({}); api.reopenTask.mockResolvedValue({});
    app("/hr/employees/e1");
    await screen.findByText("Standard onboarding", { selector: "strong" });
    fireEvent.change(await screen.findByLabelText("Checklist template"), { target: { value: "t1" } });
    fireEvent.click(screen.getByText("Start"));
    await waitFor(() => expect(api.startChecklist).toHaveBeenCalledWith("e1", { templateId: "t1" }));
    fireEvent.click(screen.getByLabelText(/Create accounts/));
    await waitFor(() => expect(api.reopenTask).toHaveBeenCalledWith("k1"));
    fireEvent.click(screen.getByText("Cancel checklist"));
    await waitFor(() => expect(api.cancelChecklist).toHaveBeenCalledWith("c1"));
  });
  it("shows the server's reason when a task can't be completed", async () => {
    api.completeTask.mockRejectedValue({ response: { data: { message: "This task is for HR." } } });
    app("/hr/employees/e1"); fireEvent.click(await screen.findByLabelText(/Sign policies/));
    await waitFor(() => expect(toast.show).toHaveBeenCalledWith("This task is for HR.", "error"));
  });
});

describe("My tasks", () => {
  it("lists what is waiting, flags overdue ones and completes them", async () => {
    api.getMyTasks.mockResolvedValue([{ id: "k9", title: "Meet the team", employeeId: "e2", employee: "Ravi K", dueDate: "2020-01-01" }]);
    api.completeTask.mockResolvedValue({});
    app("/hr/tasks");
    expect(await screen.findByText("Ravi K")).toBeTruthy(); expect(screen.getByText(/overdue/)).toBeTruthy();
    fireEvent.click(screen.getByText("Mark done"));
    await waitFor(() => expect(api.completeTask).toHaveBeenCalledWith("k9"));
  });
  it("says so when nothing is waiting, and offers a retry on failure", async () => {
    api.getMyTasks.mockRejectedValueOnce(new Error("down")).mockResolvedValue([]);
    app("/hr/tasks"); fireEvent.click(await screen.findByText("Retry"));
    expect(await screen.findByText("Nothing is waiting for you.")).toBeTruthy();
  });
});

describe("Checklist setup", () => {
  it("builds a template with several tasks", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: null });
    api.saveChecklistTemplate.mockResolvedValue({});
    app("/hr/checklist-setup");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Exit" } });
    fireEvent.change(screen.getByLabelText("Kind"), { target: { value: "OFFBOARDING" } });
    fireEvent.change(screen.getByLabelText("Task 1"), { target: { value: "Return laptop" } });
    fireEvent.click(screen.getByText("Add task"));
    fireEvent.change(screen.getByLabelText("Task 2"), { target: { value: "Exit interview" } });
    fireEvent.change(screen.getAllByLabelText("Done by")[1], { target: { value: "MANAGER" } });
    fireEvent.click(screen.getByText("Save template"));
    await waitFor(() => expect(api.saveChecklistTemplate).toHaveBeenCalledWith(null, { name: "Exit", kind: "OFFBOARDING", items: [
      { title: "Return laptop", assignee: "HR", dueAfterDays: 0 }, { title: "Exit interview", assignee: "MANAGER", dueAfterDays: 0 }] }));
  });
  it("is for administrators only", async () => {
    app("/hr/checklist-setup"); expect(await screen.findByText("Only HR administrators can change this.")).toBeTruthy();
  });
});
