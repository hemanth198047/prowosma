import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { render, screen, waitFor, cleanup, fireEvent, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const real = vi.hoisted(() => async (orig) => {
  const r = await orig();
  return Object.fromEntries(Object.keys(r).map((k) => [k, vi.fn(() => Promise.resolve({ data: [] }))]));
});
vi.mock("../../api/projects", real);
vi.mock("../../api/goals", real);
vi.mock("../../api/categories", real);
vi.mock("../../api/org", real);
vi.mock("../../api/aiMeetingAssistant", real);
vi.mock("../../api/ai", () => ({ getAIStatus: vi.fn(), suggestProject: vi.fn() }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com" }, activeWorkspace: { id: "ws1" } }) }));
vi.mock("../../hooks/useAccess", () => ({ useAccess: () => ({ can: () => true, canDo: () => true, isAdmin: true, loaded: true }) }));
vi.mock("../../context/PeopleContext", () => ({ usePeople: () => ({ people: [{ email: "kevin@x.com", name: "Kevin Wilson" }], ensureLoaded: () => {} }) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/WorkTimer", () => ({ ProjectWorkButton: () => null, ProjectTimePanel: () => null }));
vi.mock("../../components/CustomFieldValues", () => ({ default: () => null }));
vi.mock("../../components/IntegrationPanel", () => ({ default: () => null }));
vi.mock("../../components/EntityActivityTab", () => ({ default: () => null }));

import * as projectsApi from "../../api/projects";
import * as goalsApi from "../../api/goals";
import * as catApi from "../../api/categories";
import * as aiApi from "../../api/ai";
import Projects from "../../pages/Projects";

beforeEach(() => {
  projectsApi.getProjects.mockResolvedValue({ data: [{ id: "p1", name: "Website", status: "ACTIVE" }] });
  goalsApi.getGoals.mockResolvedValue({ data: [{ id: "g1", title: "Grow revenue", progress: 0 }] });
  catApi.getCategories.mockResolvedValue({ data: [{ id: "c1", name: "Marketing", icon: "" }] });
  aiApi.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

const openNew = async () => {
  render(<MemoryRouter><Projects /></MemoryRouter>);
  fireEvent.click((await screen.findAllByRole("button", { name: /New project/ }))[0]);
  return (await screen.findByRole("heading", { name: "New Project" })).closest(".modal");
};

describe("New project form", () => {
  it("is split into Basics, Organise and Advanced", async () => {
    const dlg = await openNew();
    expect(within(dlg).getByLabelText(/Name/)).toBeVisible();
    expect(within(dlg).getByLabelText(/Category/)).not.toBeVisible();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Organise/ }));
    expect(within(dlg).getByLabelText(/Category/)).toBeVisible();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Advanced/ }));
    expect(within(dlg).getByLabelText(/Project Type/)).toBeVisible();
    expect(within(dlg).getByRole("button", { name: "Create" })).toBeInTheDocument();
  });

  it("marks a tab that holds a value", async () => {
    const dlg = await openNew();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Organise/ }));
    fireEvent.change(within(dlg).getByLabelText(/Category/), { target: { value: "c1" } });
    expect(within(dlg).getByRole("tab", { name: /Organise/ }).querySelector(".tf-dot")).not.toBeNull();
    expect(within(dlg).getByRole("tab", { name: /Advanced/ }).querySelector(".tf-dot")).toBeNull();
  });

  it("fills empty fields with AI (including the team), marks them, and can undo", async () => {
    aiApi.suggestProject.mockResolvedValue({ data: { fields: { description: "New site.", categoryId: "c1", linkedGoalId: "g1", team: ["kevin@x.com"], projectType: "KANBAN" } } });
    const dlg = await openNew();
    fireEvent.change(within(dlg).getByLabelText(/Name/), { target: { value: "Website redesign with Kevin" } });
    fireEvent.click(await within(dlg).findByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByText(/Filled in description, category, goal, type, team/)).toBeInTheDocument();
    expect(within(dlg).getByLabelText(/Description/)).toHaveValue("New site.");
    expect(within(dlg).getByLabelText(/Category/)).toHaveValue("c1");
    expect(within(dlg).getByText("Kevin Wilson")).toBeInTheDocument();
    expect(within(dlg).getAllByText("AI suggested").length).toBe(5);
    fireEvent.change(within(dlg).getByLabelText(/Category/), { target: { value: "" } });
    expect(within(dlg).getAllByText("AI suggested").length).toBe(4);
    fireEvent.click(within(dlg).getByRole("button", { name: "Undo" }));
    expect(within(dlg).getByLabelText(/Description/)).toHaveValue("");
    expect(within(dlg).queryByText("Kevin Wilson")).not.toBeInTheDocument();
    expect(within(dlg).queryByText("AI suggested")).not.toBeInTheDocument();
  });

  it("has no AI button when AI is off", async () => {
    aiApi.getAIStatus.mockResolvedValue({ data: { state: "OFF" } });
    const dlg = await openNew();
    await waitFor(() => expect(aiApi.getAIStatus).toHaveBeenCalled());
    expect(within(dlg).queryByRole("button", { name: /Fill with AI/ })).not.toBeInTheDocument();
  });
});
