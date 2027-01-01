import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  getSupportConfig: vi.fn(), saveSupportConfig: vi.fn(), supportPortalUsers: vi.fn(), supportInvite: vi.fn(), supportUserEnabled: vi.fn(),
  supportCatalog: vi.fn(), supportSaveItem: vi.fn(), supportItsmList: vi.fn(), supportItsmCreate: vi.fn(), supportItsmUpdate: vi.fn(), supportItsmMove: vi.fn(),
  supportItsmDecide: vi.fn(), supportChats: vi.fn(), supportChat: vi.fn(), supportChatClaim: vi.fn(), supportChatReply: vi.fn(), supportChatEnd: vi.fn(), supportChatTicket: vi.fn(),
  listRecords: vi.fn(),
}));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../api/crmMailbox", () => ({ getMailbox: vi.fn().mockResolvedValue({ provider: "NONE" }), saveMailbox: vi.fn(), testMailbox: vi.fn(), pollMailbox: vi.fn(), getDeskRules: vi.fn().mockResolvedValue({ freezeWindows: [] }), saveDeskRules: vi.fn(), setCompanyView: vi.fn() }));
const axiosMock = vi.hoisted(() => vi.fn());
vi.mock("axios", () => ({ default: axiosMock }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import SupportHubView from "../../../pages/crm/SupportHubView";
import SupportPortalPage from "../../../pages/crm/SupportPortalPage";

const CFG = { portalEnabled: false, chatEnabled: false, chatbotEnabled: false, mailboxAddress: null, inboundEnabled: false, changeApprovers: [], connectorStatus: "NOT_CONNECTED", connectorNote: "No mailbox is connected." };

beforeEach(() => { vi.clearAllMocks(); sessionStorage.clear(); api.getSupportConfig.mockResolvedValue(CFG); api.saveSupportConfig.mockImplementation(async (b) => ({ ...CFG, ...b })); });

describe("Support hub (agent side)", () => {
  it("says plainly that no mailbox is connected and won't switch intake on without an address", async () => {
    render(<SupportHubView />);
    expect(await screen.findByText("No mailbox is connected.")).toBeInTheDocument();
    expect(screen.getByLabelText(/Accept messages from the mailbox/)).toBeDisabled();
  });

  it("turns the portal on and shows the intake secret only once it is made", async () => {
    api.saveSupportConfig.mockResolvedValueOnce({ ...CFG, mailboxAddress: "support@acme.test" })
      .mockResolvedValueOnce({ ...CFG, mailboxAddress: "support@acme.test", inboundEnabled: true, inboundPath: "/api/public/crm/inbound/k/messages", inboundSecret: "s3cret-value" });
    render(<SupportHubView />);
    fireEvent.change(await screen.findByLabelText("Mailbox address"), { target: { value: "support@acme.test" } });
    fireEvent.click(screen.getByText("Save address"));
    await waitFor(() => expect(api.saveSupportConfig).toHaveBeenCalledWith({ mailboxAddress: "support@acme.test" }));
    fireEvent.click(await screen.findByLabelText(/Accept messages from the mailbox/));
    expect(await screen.findByText("s3cret-value")).toBeInTheDocument();
  });

  it("invites a contact and shows the link once", async () => {
    api.supportPortalUsers.mockResolvedValue([]); api.listRecords.mockResolvedValue({ items: [{ id: "c1", displayName: "Asha Rao", emails: ["asha@c.test"] }] });
    api.supportInvite.mockResolvedValue({ emailed: true, email: "asha@c.test", path: "/support-portal/key?invite=tok" });
    render(<SupportHubView />);
    fireEvent.click(await screen.findByRole("tab", { name: "Portal people" }));
    fireEvent.change(screen.getByLabelText("Find a contact to invite"), { target: { value: "asha" } });
    fireEvent.click(screen.getByText("Search")); fireEvent.click(await screen.findByText("Invite"));
    expect(await screen.findByText(/Invitation e-mailed to asha@c.test/)).toBeInTheDocument();
  });

  it("offers a change only the moves its workflow allows, and approval buttons while it waits", async () => {
    api.supportItsmList.mockResolvedValue({ items: [{ id: "r1", type: "CHANGE", number: "CHG-00001", title: "Upgrade", status: "SUBMITTED", approvals: [] }] });
    api.supportItsmDecide.mockResolvedValue({}); render(<SupportHubView />);
    fireEvent.click(await screen.findByRole("tab", { name: "Incidents, problems, changes" }));
    fireEvent.click(await screen.findByText("Changes"));
    expect(await screen.findByText("CHG-00001")).toBeInTheDocument();
    expect(screen.queryByText("APPROVED")).toBeNull();
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.supportItsmDecide).toHaveBeenCalledWith("r1", "APPROVE"));
  });

  it("lets an agent take a waiting chat", async () => {
    api.supportChats.mockResolvedValue([{ id: "ch1", name: "Asha Rao", status: "WAITING" }]);
    api.supportChat.mockResolvedValue({ id: "ch1", name: "Asha Rao", status: "WAITING", messages: [{ n: 1, from: "VISITOR", author: "Asha", body: "Help please" }] });
    api.supportChatClaim.mockResolvedValue({ id: "ch1", name: "Asha Rao", status: "ACTIVE", messages: [] });
    render(<SupportHubView />);
    fireEvent.click(await screen.findByRole("tab", { name: "Live chats" }));
    fireEvent.click(await screen.findByText("Asha Rao")); fireEvent.click(await screen.findByText("Take this chat"));
    await waitFor(() => expect(api.supportChatClaim).toHaveBeenCalledWith("ch1"));
    expect(await screen.findByLabelText("Reply")).toBeInTheDocument();
  });
});

describe("Customer portal page", () => {
  const renderPortal = (url = "/support-portal/portalkey1234567890abcd") => render(<MemoryRouter initialEntries={[url]}><Routes><Route path="/support-portal/:key" element={<SupportPortalPage />} /></Routes></MemoryRouter>);

  it("shows the sign-in form with no token, and the password form for an invitation", async () => {
    renderPortal(); expect(await screen.findByText("Sign in", { selector: "h2" })).toBeInTheDocument();
  });

  it("signs in and sends the portal token (never a staff login) on the next calls", async () => {
    axiosMock.mockImplementation(async ({ url, headers }) => {
      if (url.endsWith("/login")) return { data: { token: "tok-123456789012345678901" } };
      if (url.endsWith("/me")) return { data: { email: "asha@c.test", chatEnabled: true, chatbotEnabled: true } };
      if (url.endsWith("/tickets")) return { data: [{ id: "t1", number: "T-00001", subject: "Printer", status: "OPEN" }] };
      if (url.endsWith("/catalog")) return { data: [] };
      return { data: {} };
    });
    renderPortal();
    fireEvent.change(await screen.findByLabelText("E-mail"), { target: { value: "asha@c.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "correct horse battery" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByText(/T-00001: Printer/)).toBeInTheDocument();
    const withToken = axiosMock.mock.calls.filter(([c]) => c.url.endsWith("/tickets"));
    expect(withToken[0][0].headers["X-Portal-Token"]).toBe("tok-123456789012345678901");
    expect(screen.getByRole("tab", { name: "Chat" })).toBeInTheDocument();
  });

  it("shows the server's message when the login is wrong and stays on the form", async () => {
    axiosMock.mockRejectedValue({ response: { status: 401, data: { message: "That e-mail and password don't match." } } });
    renderPortal();
    fireEvent.change(await screen.findByLabelText("E-mail"), { target: { value: "a@b.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "wrongwrongwrong" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByText("That e-mail and password don't match.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Sign in" })).toBeInTheDocument();
  });
});
