import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { render, screen, waitFor, cleanup, fireEvent, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

vi.mock("../../api/goals", async (orig) => {
  const real = await orig();
  return Object.fromEntries(Object.keys(real).map((k) => [k, vi.fn(() => Promise.resolve({ data: [] }))]));
});
vi.mock("../../api/ai", () => ({ getAIStatus: vi.fn(), suggestGoal: vi.fn() }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com" }, activeWorkspace: { id: "ws1" } }) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/CanDo", () => ({ default: ({ children }) => children }));

import * as goalsApi from "../../api/goals";
import * as aiApi from "../../api/ai";
import Goals from "../../pages/Goals";

beforeEach(() => {
  goalsApi.getGoals.mockResolvedValue({ data: [{ id: "g1", title: "Grow revenue", status: "ACTIVE", level: "COMPANY", progress: 10, subGoals: [], keyResults: [] }] });
  aiApi.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

const openNew = async () => {
  render(<MemoryRouter><Goals /></MemoryRouter>);
  fireEvent.click(await screen.findByRole("button", { name: /\+ New Goal/ }));
  return (await screen.findByRole("heading", { name: "New Goal" })).closest(".modal");
};

describe("New goal form", () => {
  it("has Basics and Alignment tabs", async () => {
    const dlg = await openNew();
    expect(within(dlg).getByLabelText(/Title/)).toBeVisible();
    expect(within(dlg).getByLabelText(/Quarter/)).not.toBeVisible();
    fireEvent.click(within(dlg).getByRole("tab", { name: /Alignment/ }));
    expect(within(dlg).getByLabelText(/Quarter/)).toBeVisible();
    expect(within(dlg).getByRole("button", { name: "Save Goal" })).toBeInTheDocument();
  });

  it("fills empty fields with AI, marks them, and can undo", async () => {
    aiApi.suggestGoal.mockResolvedValue({ data: { fields: { description: "Lift sales.", level: "TEAM", quarter: "Q1 2026", parentGoalId: "g1" } } });
    const dlg = await openNew();
    fireEvent.change(within(dlg).getByLabelText(/Title/), { target: { value: "Grow sales" } });
    fireEvent.click(await within(dlg).findByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByText(/Filled in description, level, quarter, parent goal/)).toBeInTheDocument();
    expect(within(dlg).getByLabelText(/Description/)).toHaveValue("Lift sales.");
    expect(within(dlg).getByLabelText(/Quarter/)).toHaveValue("Q1 2026");
    expect(within(dlg).getAllByText("AI suggested").length).toBe(4);
    fireEvent.change(within(dlg).getByLabelText(/Quarter/), { target: { value: "Q2 2026" } });
    expect(within(dlg).getAllByText("AI suggested").length).toBe(3);
    fireEvent.click(within(dlg).getByRole("button", { name: "Undo" }));
    expect(within(dlg).getByLabelText(/Description/)).toHaveValue("");
    expect(within(dlg).getByLabelText(/Quarter/)).toHaveValue("");
  });

  it("has no AI button when AI is off, and shows an error without losing the form", async () => {
    aiApi.getAIStatus.mockResolvedValue({ data: { state: "OFF" } });
    let dlg = await openNew();
    await waitFor(() => expect(aiApi.getAIStatus).toHaveBeenCalled());
    expect(within(dlg).queryByRole("button", { name: /Fill with AI/ })).not.toBeInTheDocument();
    cleanup();
    aiApi.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
    aiApi.suggestGoal.mockRejectedValue({ response: { data: { message: "switched off" } } });
    dlg = await openNew();
    fireEvent.change(within(dlg).getByLabelText(/Title/), { target: { value: "Grow sales" } });
    fireEvent.click(await within(dlg).findByRole("button", { name: /Fill with AI/ }));
    expect(await within(dlg).findByRole("alert")).toBeInTheDocument();
    expect(within(dlg).getByLabelText(/Title/)).toHaveValue("Grow sales");
  });
});
