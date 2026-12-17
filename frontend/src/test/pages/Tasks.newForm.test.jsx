import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { render, screen, waitFor, cleanup, fireEvent, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

vi.mock("../../api/tasks", () => ({ getTasks: vi.fn(), createTask: vi.fn(), updateTask: vi.fn(), patchTask: vi.fn(), deleteTask: vi.fn() }));
vi.mock("../../api/projects", () => ({ getProjects: vi.fn() }));
vi.mock("../../api/team", () => ({ getTeamMembers: vi.fn() }));
vi.mock("../../api/goals", () => ({ getGoals: vi.fn(), toggleStep: vi.fn(), deleteStep: vi.fn(), addStep: vi.fn(), updateSubGoal: vi.fn(), addStepComment: vi.fn(), deleteStepComment: vi.fn(), addStepAttachment: vi.fn(), deleteStepAttachment: vi.fn(), addStepDependency: vi.fn(), removeStepDependency: vi.fn() }));
vi.mock("../../api/docs", () => ({ getDocs: vi.fn() }));
vi.mock("../../api/ai", () => ({ getAIStatus: vi.fn(), suggestTask: vi.fn() }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com" }, activeWorkspace: { id: "ws1" } }) }));
const toast = vi.fn();
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: toast }) }));
vi.mock("../../components/TaskComments", () => ({ default: () => null }));
vi.mock("../../components/TimeTracker", () => ({ default: () => null }));
vi.mock("../../components/FileAttachments", () => ({ default: () => null }));
vi.mock("../../components/TaskDependencies", () => ({ default: () => null }));
vi.mock("../../components/IntegrationPanel", () => ({ default: () => null }));
vi.mock("../../components/CustomFieldValues", () => ({ default: () => null }));
vi.mock("../../components/TaskHistory", () => ({ default: () => null }));
vi.mock("../../components/TaskTable", () => ({ default: () => null }));

import * as tasksApi from "../../api/tasks";
import * as projectsApi from "../../api/projects";
import * as teamApi from "../../api/team";
import * as goalsApi from "../../api/goals";
import * as docsApi from "../../api/docs";
import * as aiApi from "../../api/ai";
import Tasks from "../../pages/Tasks";

const MEMBERS = [{ id: "m1", name: "Maya Rao", email: "maya@x.com" }, { id: "m2", name: "Ravi K", email: "ravi@x.com" }];
const PROJECTS = [{ id: "p1", name: "Billing" }];

beforeEach(() => {
  tasksApi.getTasks.mockResolvedValue({ data: [] });
  projectsApi.getProjects.mockResolvedValue({ data: PROJECTS });
  teamApi.getTeamMembers.mockResolvedValue({ data: MEMBERS });
  goalsApi.getGoals.mockResolvedValue({ data: [] });
  docsApi.getDocs.mockResolvedValue({ data: [] });
  aiApi.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

const openNew = async () => {
  render(<MemoryRouter initialEntries={["/tasks?newTask=true"]}><Tasks /></MemoryRouter>);
  return screen.findByRole("dialog", { name: "New Task" });
};

describe("New task form", () => {
  it("is split into tabs, and the fields on other tabs are one click away", async () => {
    const dlg = await openNew();
    expect(within(dlg).getByRole("tab", { name: /Basics/ })).toHaveAttribute("aria-selected", "true");
    expect(within(dlg).getByLabelText(/Title/)).toBeVisible();
    expect(within(dlg).getByLabelText("Recurrence")).not.toBeVisible();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Planning/ }));
    expect(within(dlg).getByLabelText("Recurrence")).toBeVisible();
    expect(within(dlg).getByLabelText(/Title/)).not.toBeVisible();
    expect(within(dlg).getByRole("button", { name: "Save" })).toBeInTheDocument();
  });

  it("marks a tab that holds a non-default value", async () => {
    const dlg = await openNew();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Planning/ }));
    fireEvent.change(within(dlg).getByLabelText("Recurrence"), { target: { value: "WEEKLY" } });
    expect(within(dlg).getByRole("tab", { name: /Planning/ }).querySelector(".tf-dot")).not.toBeNull();
    expect(within(dlg).getByRole("tab", { name: /Basics/ }).querySelector(".tf-dot")).toBeNull();
  });

  it("hides 'Fill with AI' when AI is not on", async () => {
    aiApi.getAIStatus.mockResolvedValue({ data: { state: "OFF" } });
    const dlg = await openNew();
    await waitFor(() => expect(aiApi.getAIStatus).toHaveBeenCalled());
    expect(within(dlg).queryByRole("button", { name: /Fill with AI/ })).not.toBeInTheDocument();
  });

  it("fills the empty fields, marks them, can be undone, and clears a mark when the person edits that field", async () => {
    aiApi.suggestTask.mockResolvedValue({ data: { fields: { projectId: "p1", assigneeIds: ["m1"], priority: "HIGH", tags: ["sales"] } } });
    const dlg = await openNew();
    fireEvent.change(within(dlg).getByLabelText(/Title/), { target: { value: "Send proposal to Maya" } });
    fireEvent.click(await within(dlg).findByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByText(/Filled in project, assignee, priority, tags/)).toBeInTheDocument();
    expect(within(dlg).getByLabelText(/Project/)).toHaveValue("p1");
    expect(within(dlg).getByLabelText(/Assignee/)).toHaveValue("m1");
    expect(within(dlg).getByLabelText(/Priority/)).toHaveValue("HIGH");
    expect(within(dlg).getAllByText("AI suggested").length).toBe(4);   // project, assignee, priority, and tags (on the Planning tab)
    fireEvent.change(within(dlg).getByLabelText(/Priority/), { target: { value: "LOW" } });
    expect(within(dlg).getAllByText("AI suggested").length).toBe(3);
    fireEvent.click(within(dlg).getByRole("button", { name: "Undo" }));
    expect(within(dlg).getByLabelText(/Project/)).toHaveValue("");
    expect(within(dlg).getByLabelText(/Assignee/)).toHaveValue("");
    expect(within(dlg).queryByText("AI suggested")).not.toBeInTheDocument();
  });

  it("says so when there was nothing to fill, and shows an error without losing the form", async () => {
    aiApi.suggestTask.mockResolvedValueOnce({ data: { fields: {} } });
    const dlg = await openNew();
    fireEvent.change(within(dlg).getByLabelText(/Title/), { target: { value: "Plan the thing" } });
    fireEvent.click(await within(dlg).findByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByText(/didn't find anything more/)).toBeInTheDocument();
    aiApi.suggestTask.mockRejectedValueOnce({ response: { data: { message: "AI form filling is switched off for this workspace." } } });
    fireEvent.click(within(dlg).getByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByRole("alert")).toBeInTheDocument();
    expect(within(dlg).getByLabelText(/Title/)).toHaveValue("Plan the thing");
  });
});
