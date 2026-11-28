import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { render, screen, cleanup, fireEvent, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

vi.mock("../../api/tasks", () => ({ getTasks: vi.fn(), createTask: vi.fn(), updateTask: vi.fn(), patchTask: vi.fn(), deleteTask: vi.fn() }));
vi.mock("../../api/projects", () => ({ getProjects: vi.fn() }));
vi.mock("../../api/team", () => ({ getTeamMembers: vi.fn() }));
vi.mock("../../api/goals", () => ({ getGoals: vi.fn(), toggleStep: vi.fn(), deleteStep: vi.fn(), addStep: vi.fn(), updateSubGoal: vi.fn(), addStepComment: vi.fn(), deleteStepComment: vi.fn(), addStepAttachment: vi.fn(), deleteStepAttachment: vi.fn(), addStepDependency: vi.fn(), removeStepDependency: vi.fn() }));
vi.mock("../../api/docs", () => ({ getDocs: vi.fn() }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com" }, activeWorkspace: { id: "ws1" } }) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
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
import Tasks from "../../pages/Tasks";

const T = (id, title, status) => ({ id, title, status, priority: "MEDIUM", assigneeIds: [], tags: [] });

beforeEach(() => {
  tasksApi.getTasks.mockResolvedValue({ data: [T("1", "Plan shoot", "TODO"), T("2", "Edit reel", "IN_PROGRESS"), T("3", "Deliver cut", "DONE")] });
  projectsApi.getProjects.mockResolvedValue({ data: [] });
  teamApi.getTeamMembers.mockResolvedValue({ data: [] });
  goalsApi.getGoals.mockResolvedValue({ data: [] });
  docsApi.getDocs.mockResolvedValue({ data: [] });
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

describe("Tasks: status filter", () => {
  it("can select To do and In progress together, and shows both but not Done", async () => {
    render(<MemoryRouter><Tasks /></MemoryRouter>);
    await screen.findByRole("button", { name: "Plan shoot" });
    const status = screen.getByRole("group", { name: "Status" });
    fireEvent.click(within(status).getByRole("button", { name: /To do/ }));
    fireEvent.click(within(status).getByRole("button", { name: /In progress/ }));
    expect(within(status).getByRole("button", { name: /To do/ })).toHaveAttribute("aria-pressed", "true");
    expect(within(status).getByRole("button", { name: /In progress/ })).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByRole("button", { name: "Plan shoot" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Edit reel" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Deliver cut" })).not.toBeInTheDocument();
    fireEvent.click(within(status).getByRole("button", { name: /To do/ }));        // untick one
    expect(screen.queryByRole("button", { name: "Plan shoot" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Edit reel" })).toBeInTheDocument();
  });
});
