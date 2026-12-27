import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSuccessPlans: vi.fn(), getPlaybooks: vi.fn(), createSuccessPlan: vi.fn(), updateSuccessPlan: vi.fn(), tickSuccessStep: vi.fn(), getCustomPlaybooks: vi.fn(), getSurveyTrigger: vi.fn(), getSuccessPlanReport: vi.fn(), saveSurveyTrigger: vi.fn(), saveCustomPlaybook: vi.fn(), deleteCustomPlaybook: vi.fn() }));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import SuccessPlans from "../../../pages/crm/SuccessPlans";

const PLAN = { id: "p1", title: "Onboarding plan", status: "ACTIVE", steps: [{ id: "s1", text: "Kick-off call", done: false, dueDate: "2027-01-05" }, { id: "s2", text: "Training", done: true, doneBy: "a@b.com" }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.getSuccessPlans.mockResolvedValue([PLAN]);
  api.getPlaybooks.mockResolvedValue({ ONBOARDING: [], RENEWAL: [], "CUSTOM:x1": [] });
  api.getSurveyTrigger.mockResolvedValue({ playbook: "", csatAtMost: 2, npsAtMost: 6 });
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

  it("saves which playbook a poor survey answer starts, and steps can be marked to run by themselves", async () => {
    api.saveSurveyTrigger.mockResolvedValue({}); api.saveCustomPlaybook.mockResolvedValue({});
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    const form = await screen.findByRole("form", { name: "Poor survey answer" });
    await waitFor(() => expect(form.querySelectorAll("option").length).toBeGreaterThan(1));
    fireEvent.change(form.querySelector("select"), { target: { value: "RENEWAL" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.saveSurveyTrigger).toHaveBeenCalledWith({ playbook: "RENEWAL", csatAtMost: 2, npsAtMost: 6 }));
    const pb = screen.getByRole("form", { name: "New playbook" });
    fireEvent.change(pb.querySelector("input"), { target: { value: "Care" } });
    fireEvent.change(pb.querySelector("textarea"), { target: { value: "Call them | 0 | follow_up\nPlain step | 3" } });
    fireEvent.submit(pb);
    await waitFor(() => expect(api.saveCustomPlaybook).toHaveBeenCalledWith(null, { name: "Care", steps: [{ text: "Call them", days: "0", auto: "FOLLOW_UP" }, { text: "Plain step", days: "3" }] }));
  });

  it("saves a playbook step with a tag action and an event to wait for, and shows a waiting step", async () => {
    api.saveCustomPlaybook.mockResolvedValue({});
    api.getSuccessPlans.mockResolvedValue([{ ...PLAN, steps: [{ id: "w1", text: "Ticket closed", done: false, waitFor: "TICKET_RESOLVED", auto: "ADD_TAG", autoArg: "supported" }, { id: "w2", text: "Deal won", done: true, waitFor: "DEAL_WON", eventAt: "2027-01-02T00:00:00Z" }] }]);
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    expect(await screen.findByText(/waits for: a ticket resolved/)).toBeTruthy();
    expect(screen.getByText(/the system will add a tag \(supported\) when that happens/)).toBeTruthy();
    expect(screen.getByText(/ticked by the system when it happened/)).toBeTruthy();
    const pb = screen.getByRole("form", { name: "New playbook" });
    fireEvent.change(pb.querySelector("input"), { target: { value: "Watch" } });
    fireEvent.change(pb.querySelector("textarea"), { target: { value: "Wait for ticket | 5 | add_tag:supported | ticket_resolved\nOpen ticket | 0 | CREATE_TICKET:high" } });
    fireEvent.submit(pb);
    await waitFor(() => expect(api.saveCustomPlaybook).toHaveBeenCalledWith(null, { name: "Watch", steps: [{ text: "Wait for ticket", days: "5", auto: "ADD_TAG", autoArg: "supported", waitFor: "TICKET_RESOLVED" }, { text: "Open ticket", days: "0", auto: "CREATE_TICKET", autoArg: "high" }] }));
  });

  it("shows the plan report to CRM admins", async () => {
    api.getSuccessPlanReport.mockResolvedValue({ plansByStatus: { ACTIVE: 3, DONE: 1, CANCELLED: 0 }, openSteps: 7, doneSteps: 4, overdueSteps: [{ plan: "Renewal plan", step: "Send quote", dueDate: "2026-12-01" }] });
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    fireEvent.click(await screen.findByRole("button", { name: "Show plan report" }));
    expect(await screen.findByText(/Active 3, done 1/)).toBeTruthy();
    expect(screen.getByText(/Send quote/)).toBeTruthy();
  });

  it("says when an automatic step was not carried out, and blocks saving the setting if it could not be loaded", async () => {
    api.getSuccessPlans.mockResolvedValue([{ ...PLAN, steps: [{ id: "s1", text: "Mail them", done: false, auto: "EMAIL_OWNER", autoRanAt: "2027-01-01T00:00:00Z", autoResult: "SKIPPED: the owner is not a member of this workspace" }] }]);
    api.getSurveyTrigger.mockRejectedValue(new Error("down"));
    render(<SuccessPlans company={{ id: "c1" }} can={() => true} />);
    expect(await screen.findByText(/not carried out \(skipped: the owner is not a member/)).toBeTruthy();
    const form = await screen.findByRole("form", { name: "Poor survey answer" });
    expect(form.querySelector("button[type=submit]").disabled).toBe(true);
  });
});
