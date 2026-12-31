import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const api = vi.hoisted(() => ({ ccAskSettings: vi.fn(), ccSaveAskSettings: vi.fn(), ccAsk: vi.fn(), ccFollowups: vi.fn(), ccRefreshFollowups: vi.fn(), ccFollowupAction: vi.fn(), ccDiagnostics: vi.fn(), ccRemediate: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import { AskPanel, FollowupsPanel, DiagnosticsPanel } from "../../components/command/CommandAssistPanels";
const wrap = (ui) => render(<MemoryRouter>{ui}</MemoryRouter>);

beforeEach(() => vi.clearAllMocks());

describe("Ask", () => {
  it("is off until a manager switches it on", async () => {
    api.ccAskSettings.mockResolvedValue({ enabled: false });
    api.ccSaveAskSettings.mockResolvedValue({ enabled: true });
    wrap(<AskPanel manager />);
    expect(await screen.findByRole("status")).toHaveTextContent("switched off");
    fireEvent.click(screen.getByRole("checkbox"));
    await waitFor(() => expect(api.ccSaveAskSettings).toHaveBeenCalledWith({ enabled: true }));
    expect(await screen.findByLabelText("Your question")).toBeInTheDocument();
  });
  it("shows the answer with its sources and says when the AI was not used", async () => {
    api.ccAskSettings.mockResolvedValue({ enabled: true });
    api.ccAsk.mockResolvedValue({ mode: "RECORDS_ONLY", answer: "Here is what the records show:\n[C1] 2 invoices overdue", note: "AI is switched off", citations: [{ id: "C1", text: "2 invoices overdue", link: "/invoices" }] });
    wrap(<AskPanel manager={false} />);
    fireEvent.change(await screen.findByLabelText("Your question"), { target: { value: "Which invoices are overdue?" } });
    fireEvent.click(screen.getByRole("button", { name: "Ask" }));
    const region = await screen.findByRole("region", { name: "Answer" });
    expect(region).toHaveTextContent("without the AI"); expect(region).toHaveTextContent("AI is switched off");
    expect(screen.getByLabelText("Sources")).toHaveTextContent("[C1] 2 invoices overdue");
  });
});

describe("Follow-ups and diagnostics", () => {
  it("lists follow-ups and lets a person snooze one", async () => {
    api.ccRefreshFollowups.mockResolvedValue([{ id: "f1", priority: "HIGH", text: "Work through: invoices (12)", link: "/invoices" }]);
    api.ccFollowups.mockResolvedValue([]); api.ccFollowupAction.mockResolvedValue({});
    wrap(<FollowupsPanel />);
    expect(await screen.findByText(/Work through: invoices/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Snooze 3 days" }));
    await waitFor(() => expect(api.ccFollowupAction).toHaveBeenCalledWith("f1", "snooze", 3));
    expect(await screen.findByText("No follow-ups right now.")).toBeInTheDocument();
  });
  it("shows a proposal with its steps, test and undo and has no button that applies it", async () => {
    api.ccDiagnostics.mockResolvedValue({ rule: "These are read-only checks.", checked: ["AI switch"], findings: [{ code: "AI_SWITCHED_OFF", severity: "WARN", status: "PROPOSED", title: "AI is switched off", whatWeSee: "The kill switch is on.", proposal: "Switch it back on.", steps: "Open AI governance.", test: "Ask a question.", rollback: "Switch it off again.", link: "/ai-governance" }] });
    api.ccRemediate.mockResolvedValue({});
    wrap(<DiagnosticsPanel />);
    expect(await screen.findByText("Switch it off again.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /apply|fix it|repair/i })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "I'm taking this on" }));
    await waitFor(() => expect(api.ccRemediate).toHaveBeenCalledWith("AI_SWITCHED_OFF", "ACKNOWLEDGED", ""));
  });
});
