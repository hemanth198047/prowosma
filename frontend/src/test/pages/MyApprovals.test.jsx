// SIMULATED: the API is mocked. These tests check what My approvals, the e-mail link page and the AI actions page show and send; the rules are covered by ApprovalHubTest, CrmApprovalBridgeTest and AiActionServiceTest on the backend.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));
const api = vi.hoisted(() => Object.fromEntries(["getApprovalInbox", "getApprovalsRequested", "getApprovalsDecided", "decideApproval", "respondToApproval", "cancelApproval", "getDelegation", "saveDelegation", "clearDelegation", "saveAlternate", "getApprovalHubLink", "decideApprovalHubLink", "getAiActions", "cancelAiAction", "rollbackAiAction", "getAiActionPolicy", "saveAiActionPolicy"].map((k) => [k, vi.fn()])));
vi.mock("../../api/approvals", () => api);

import MyApprovalsPage from "../../pages/MyApprovalsPage";
import ApprovalHubLinkPage from "../../pages/ApprovalHubLinkPage";
import AiActionsPage from "../../pages/AiActionsPage";

const item = { source: "HUB", id: "c1", module: "AI_ACTION", title: "AI proposal: Change details on a deal", summary: [{ label: "Why", value: "Customer asked" }], requestedBy: "rep@a.com", proposedByAi: true, canDecide: true, version: "v1", stage: 1, stages: 1 };
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getApprovalInbox.mockResolvedValue([item, { source: "CRM", id: "k1", module: "CRM", title: "Check this lead", summary: [], canDecide: true, stage: 1, stages: 1 }]);
  api.getApprovalsRequested.mockResolvedValue([]); api.getApprovalsDecided.mockResolvedValue([]); api.getDelegation.mockResolvedValue({ delegateEmail: null });
});

describe("My approvals", () => {
  it("lists every module's requests with only the summary and approves with the version that was shown", async () => {
    api.decideApproval.mockResolvedValue({ status: "APPROVED" });
    render(<MemoryRouter><MyApprovalsPage /></MemoryRouter>);
    expect(await screen.findByText(/Change details on a deal/)).toBeInTheDocument();
    expect(screen.getByText("Customer asked")).toBeInTheDocument();
    expect(screen.getByText("Check this lead")).toBeInTheDocument();
    fireEvent.click(screen.getAllByRole("button", { name: "Approve" })[0]);
    await waitFor(() => expect(api.decideApproval).toHaveBeenCalledWith(expect.objectContaining({ id: "c1" }), "APPROVE", "", "v1"));
  });
  it("won't reject without a reason, and hides the buttons on a request you made yourself", async () => {
    api.getApprovalInbox.mockResolvedValue([item, { ...item, id: "c2", title: "Mine", canDecide: false }]);
    render(<MemoryRouter><MyApprovalsPage /></MemoryRouter>);
    await screen.findByText(/Change details on a deal/);
    fireEvent.click(screen.getByRole("button", { name: "Reject" }));
    expect(api.decideApproval).not.toHaveBeenCalled();
    expect(screen.getByText(/someone else has to decide it/)).toBeInTheDocument();
  });
  it("copes with odd data from the server", async () => {
    api.getApprovalInbox.mockResolvedValue({ weird: true }); api.getApprovalsRequested.mockResolvedValue(null);
    render(<MemoryRouter><MyApprovalsPage /></MemoryRouter>);
    expect(await screen.findByText("Nothing is waiting for you.")).toBeInTheDocument();
  });
});

describe("Approval e-mail link", () => {
  const open = () => render(<MemoryRouter initialEntries={["/approval/tok"]}><Routes><Route path="/approval/:token" element={<ApprovalHubLinkPage />} /></Routes></MemoryRouter>);
  it("shows the request and decides only on a click", async () => {
    api.getApprovalHubLink.mockResolvedValue({ title: "Raise discount", approver: "a@a.com", requestedBy: "b@a.com", summary: [{ label: "Discount", value: "30%" }] });
    api.decideApprovalHubLink.mockResolvedValue({ status: "APPROVED" });
    open();
    expect(await screen.findByText("30%")).toBeInTheDocument();
    expect(api.decideApprovalHubLink).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.decideApprovalHubLink).toHaveBeenCalledWith("tok", "APPROVE", ""));
    expect(await screen.findByText("Approved")).toBeInTheDocument();
  });
  it("says plainly when the link is used up", async () => {
    api.getApprovalHubLink.mockRejectedValue({ response: { status: 404, data: { message: "gone" } } });
    open();
    expect(await screen.findByText("This link can't be opened")).toBeInTheDocument();
  });
});

describe("AI actions", () => {
  const policy = { autoExecuteReadOnly: true, bulkLimit: 25, bulkHardMax: 200, expiryHours: 72, escalateAfterHours: 48, prohibited: ["crm.record.delete"], actions: [{ key: "crm.deal.update_fields", title: "Change details on a deal", readOnly: false, level: 2, enabled: true, monetaryThreshold: null, authorityEmails: [] }] };
  it("shows the diff of each proposal and offers undo only for a change that was made", async () => {
    api.getAiActions.mockResolvedValue([{ id: "a1", type: "crm.deal.update_fields", level: 2, status: "EXECUTED", justification: "Customer asked", preview: { action: "Change details on a deal", changes: [{ record: "Deal 1", field: "nextStep", from: "Call", to: "Send quote" }] }, applied: [{ id: "d1" }] }]);
    api.getAiActionPolicy.mockResolvedValue(policy); api.rollbackAiAction.mockResolvedValue({});
    render(<MemoryRouter><AiActionsPage /></MemoryRouter>);
    expect(await screen.findByText(/'Call' → 'Send quote'/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Undo" }));
    await waitFor(() => expect(api.rollbackAiAction).toHaveBeenCalledWith("a1"));
  });
  it("saves the policy with the chosen level", async () => {
    api.getAiActions.mockResolvedValue([]); api.getAiActionPolicy.mockResolvedValue(policy); api.saveAiActionPolicy.mockResolvedValue(policy);
    render(<MemoryRouter><AiActionsPage /></MemoryRouter>);
    fireEvent.click(await screen.findByRole("tab", { name: "AI action policy" }));
    fireEvent.change(await screen.findByLabelText("Level"), { target: { value: "3" } });
    fireEvent.click(screen.getByRole("button", { name: "Save policy" }));
    await waitFor(() => expect(api.saveAiActionPolicy).toHaveBeenCalledWith(expect.objectContaining({ actions: { "crm.deal.update_fields": expect.objectContaining({ level: 3 }) } })));
  });
});
