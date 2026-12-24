import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSuccessPlans: vi.fn(), getPlaybooks: vi.fn(), createSuccessPlan: vi.fn(), updateSuccessPlan: vi.fn(), tickSuccessStep: vi.fn(), getCustomPlaybooks: vi.fn(), saveCustomPlaybook: vi.fn(), deleteCustomPlaybook: vi.fn() }));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import SuccessPlans from "../../../pages/crm/SuccessPlans";

const PLAN = { id: "p1", title: "Onboarding plan", status: "ACTIVE", steps: [{ id: "s1", text: "Kick-off call", done: false, dueDate: "2027-01-05" }, { id: "s2", text: "Training", done: true, doneBy: "a@b.com" }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.getSuccessPlans.mockResolvedValue([PLAN]);
  api.getPlaybooks.mockResolvedValue({ ONBOARDING: [], RENEWAL: [], "CUSTOM:x1": [] });
  api.getCustomPlaybooks.mockResolvedValue([{ id: "x1", name: "Upsell", steps: [{ text: "a", days: 0 }] }]);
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

  it("offers the workspace's own playbooks by name, and lets only a configurer define them", async () => {
    const { unmount } = render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    expect(await screen.findByRole("option", { name: "Upsell playbook" })).toBeTruthy();
    expect(screen.getByText(/Our playbooks/)).toBeTruthy();
    unmount();
    render(<SuccessPlans company={{ id: "c1" }} can={(o) => o !== "SETTINGS"} />);
    await screen.findByRole("option", { name: "Upsell playbook" });
    expect(screen.queryByText(/Our playbooks/)).toBeNull();
  });

  it("saves a playbook from lines of 'text | days' and shows a refusal", async () => {
    api.saveCustomPlaybook.mockResolvedValueOnce({}).mockRejectedValueOnce({ response: { data: { message: "A playbook with that name already exists." } } });
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    const form = await screen.findByRole("form", { hidden: true, name: "New playbook" });
    fireEvent.change(screen.getByLabelText("Playbook name"), { target: { value: "Win-back" } });
    fireEvent.change(screen.getByLabelText(/Steps, one per line/), { target: { value: "Call them | 2\nSend offer" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.saveCustomPlaybook).toHaveBeenCalledWith(null, { name: "Win-back", steps: [{ text: "Call them", days: "2" }, { text: "Send offer", days: 0 }] }));
    fireEvent.submit(form);
    expect(await screen.findByText("A playbook with that name already exists.")).toBeTruthy();
  });
});
