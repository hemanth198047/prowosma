import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ emGetSettings: vi.fn(), emSaveSettings: vi.fn(), emTemplates: vi.fn(), emSaveTemplate: vi.fn(), emDeleteTemplate: vi.fn(), emPreview: vi.fn(), emTestSend: vi.fn(), emSends: vi.fn(), emSaveSend: vi.fn(), emDeleteSend: vi.fn(), emAudience: vi.fn(), emStart: vi.fn(), emPause: vi.fn(), emResume: vi.fn(), emCancel: vi.fn(), emResults: vi.fn(), emBounce: vi.fn() }));
vi.mock("../../../api/crmEmailing", () => api);
vi.mock("../../../api/crm", () => ({ mktLists: vi.fn().mockResolvedValue([{ id: "l1", name: "Warm leads" }]) }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import EmailingTab from "../../../pages/crm/EmailingTab";

const SEND = { id: "s1", name: "Spring", channel: "EMAIL", status: "DRAFT", sent: 0, failed: 0, skipped: 0 };
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.emGetSettings.mockResolvedValue({ postalAddress: "Acme, Chennai", dailyCap: 500, sentToday: 3, tracking: false, channels: [{ id: "EMAIL", live: true, note: "Delivers." }, { id: "SMS", live: false, note: "Recorded only." }, { id: "SOCIAL", live: false, note: "Not connected." }] });
  api.emTemplates.mockResolvedValue([{ id: "t1", name: "Welcome", subject: "Hi", blocks: [{ type: "TEXT", text: "x" }] }]);
  api.emSends.mockResolvedValue([SEND]);
  api.emSaveTemplate.mockResolvedValue({}); api.emSaveSend.mockResolvedValue({}); api.emStart.mockResolvedValue({}); api.emBounce.mockResolvedValue({ suppressed: true }); api.emPreview.mockResolvedValue({ html: "<p>Hello</p>" }); api.emTestSend.mockResolvedValue({}); api.emSaveSettings.mockResolvedValue({});
});

describe("EmailingTab", () => {
  it("says which channels are live and which only record", async () => {
    render(<EmailingTab />);
    expect(await screen.findByText(/SMS: Not live/)).toBeInTheDocument();
    expect(screen.getByText(/SOCIAL: Not live. Not connected/)).toBeInTheDocument();
    expect(screen.getByText(/tracking is off/)).toBeInTheDocument();
  });
  it("saves a template built from blocks", async () => {
    render(<EmailingTab />);
    await screen.findByRole("button", { name: "Preview Welcome" });
    fireEvent.change(screen.getByLabelText("Template name"), { target: { value: "Promo" } });
    fireEvent.change(screen.getByLabelText("Subject"), { target: { value: "Hello {{firstName}}" } });
    fireEvent.change(screen.getByLabelText("Block 1 text"), { target: { value: "Big news" } });
    fireEvent.click(screen.getByRole("button", { name: "Save template" }));
    await waitFor(() => expect(api.emSaveTemplate).toHaveBeenCalled());
    const [id, body] = api.emSaveTemplate.mock.calls[0];
    expect(id).toBeNull(); expect(body.blocks[0]).toEqual({ type: "TEXT", text: "Big news" }); expect(body.subject).toBe("Hello {{firstName}}");
  });
  it("previews in a sandboxed frame and sends a test only to the signed-in user", async () => {
    render(<EmailingTab />);
    fireEvent.click(await screen.findByRole("button", { name: "Preview Welcome" }));
    const frame = await screen.findByTitle("Template preview");
    expect(frame.getAttribute("sandbox")).toBe("");
    fireEvent.click(screen.getByRole("button", { name: "Send test of Welcome to me" }));
    await waitFor(() => expect(api.emTestSend).toHaveBeenCalledWith("t1"));
  });
  it("needs the exact recipient count typed before sending can start", async () => {
    api.emAudience.mockResolvedValue({ canMail: 42, leftOut: 8, dailyCap: 500 });
    render(<EmailingTab />);
    fireEvent.click(await screen.findByRole("button", { name: "Count recipients for Spring" }));
    const start = await screen.findByRole("button", { name: "Start sending Spring" });
    expect(start).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Confirm count for Spring"), { target: { value: "41" } });
    expect(start).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Confirm count for Spring"), { target: { value: "42" } });
    expect(start).not.toBeDisabled();
    fireEvent.click(start);
    await waitFor(() => expect(api.emStart).toHaveBeenCalledWith("s1", 42));
  });
  it("creates an A/B draft and shows results with the tracking note", async () => {
    api.emSends.mockResolvedValue([{ ...SEND, status: "DONE" }]);
    api.emResults.mockResolvedValue({ note: "Opens are unreliable.", variants: [{ key: "A", sent: 5, opened: 1, clicked: 0, bounced: 0 }, { key: "B", sent: 5, opened: 2, clicked: 1, bounced: 0 }] });
    render(<EmailingTab />);
    await screen.findByRole("button", { name: "Preview Welcome" });
    fireEvent.change(screen.getByLabelText("Send name"), { target: { value: "AB" } });
    fireEvent.change(screen.getByLabelText("Send list"), { target: { value: "l1" } });
    fireEvent.change(screen.getByLabelText("Template A"), { target: { value: "t1" } });
    fireEvent.change(screen.getByLabelText("Template B"), { target: { value: "t1" } });
    fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
    await waitFor(() => expect(api.emSaveSend).toHaveBeenCalled());
    expect(api.emSaveSend.mock.calls[0][1].variants).toHaveLength(2);
    expect(api.emSaveSend.mock.calls[0][1].testPercent).toBe(20);
    fireEvent.click(await screen.findByRole("button", { name: "Results of Spring" }));
    expect(await screen.findByText(/Opens are unreliable/)).toBeInTheDocument();
  });
  it("records a bounce", async () => {
    render(<EmailingTab />);
    fireEvent.change(await screen.findByLabelText("Bounced address"), { target: { value: "gone@x.test" } });
    fireEvent.click(screen.getByRole("button", { name: "Record bounce" }));
    await waitFor(() => expect(api.emBounce).toHaveBeenCalledWith({ email: "gone@x.test", kind: "HARD", reason: "" }));
  });
  it("survives hostile data", async () => {
    api.emGetSettings.mockResolvedValue(null); api.emTemplates.mockResolvedValue("x"); api.emSends.mockResolvedValue({ a: 1 });
    render(<EmailingTab />);
    expect(await screen.findByText("E-mail and messages")).toBeInTheDocument();
  });
});
