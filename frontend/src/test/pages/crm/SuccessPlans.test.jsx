import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSuccessPlans: vi.fn(), getPlaybooks: vi.fn(), createSuccessPlan: vi.fn(), updateSuccessPlan: vi.fn(), tickSuccessStep: vi.fn() }));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import SuccessPlans from "../../../pages/crm/SuccessPlans";

const PLAN = { id: "p1", title: "Onboarding plan", status: "ACTIVE", steps: [{ id: "s1", text: "Kick-off call", done: false, dueDate: "2027-01-05" }, { id: "s2", text: "Training", done: true, doneBy: "a@b.com" }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.getSuccessPlans.mockResolvedValue([PLAN]);
  api.getPlaybooks.mockResolvedValue({ ONBOARDING: [], RENEWAL: [] });
});

describe("SuccessPlans", () => {
  it("shows the steps and who finished them", async () => {
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    expect(await screen.findByText("Kick-off call")).toBeTruthy();
    expect(screen.getByText(/a@b.com/)).toBeTruthy();
  });

  it("ticks a step", async () => {
    api.tickSuccessStep.mockResolvedValue({});
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    fireEvent.click(await screen.findByLabelText(/Kick-off call/));
    await waitFor(() => expect(api.tickSuccessStep).toHaveBeenCalledWith("p1", "s1", true));
  });

  it("starts a plan from a playbook", async () => {
    api.createSuccessPlan.mockResolvedValue({});
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    const form = await screen.findByRole("form", { name: "New success plan" });
    await waitFor(() => expect(form.querySelectorAll("option").length).toBeGreaterThan(1));
    fireEvent.change(form.querySelector("select"), { target: { value: "RENEWAL" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.createSuccessPlan).toHaveBeenCalledWith("c1", { title: undefined, playbook: "RENEWAL" }));
  });

  it("is read-only without permission", async () => {
    render(<SuccessPlans company={{ id: "c1" }} can={() => false} />);
    const box = await screen.findByLabelText(/Kick-off call/);
    expect(box.disabled).toBe(true);
    expect(screen.queryByRole("form", { name: "New success plan" })).toBeNull();
  });
});
