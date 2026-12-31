import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getMailbox: vi.fn(), saveMailbox: vi.fn(), testMailbox: vi.fn(), pollMailbox: vi.fn() }));
vi.mock("../../../api/crmMailbox", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import MailboxPanel from "../../../pages/crm/MailboxPanel";

const V = { provider: "IMAP", host: "imap.example.test", port: 993, security: "SSL", username: "help@example.test", folder: "INBOX", intervalMinutes: 5, passwordSet: true, enabled: false, encryptionActive: true, note: "IMAP works with any mailbox." };
beforeEach(() => { vi.clearAllMocks(); api.getMailbox.mockResolvedValue(V); api.saveMailbox.mockImplementation(async (b) => ({ ...V, ...b, password: undefined })); });

describe("MailboxPanel", () => {
  it("shows the saved connection without ever showing the password", async () => {
    render(<MailboxPanel />);
    expect(await screen.findByDisplayValue("imap.example.test")).toBeInTheDocument();
    expect(screen.getByPlaceholderText(/Saved\. Type only to replace it/)).toHaveValue("");
  });
  it("sends the typed password once, then clears it", async () => {
    render(<MailboxPanel />);
    const pw = await screen.findByPlaceholderText(/Saved/);
    fireEvent.change(pw, { target: { value: "app-secret" } });
    fireEvent.click(screen.getByRole("button", { name: "Save connection" }));
    await waitFor(() => expect(api.saveMailbox).toHaveBeenCalled());
    expect(api.saveMailbox.mock.calls[0][0].password).toBe("app-secret");
    await waitFor(() => expect(screen.getByPlaceholderText(/Saved/)).toHaveValue(""));
  });
  it("tests the connection and reports waiting mail or the problem", async () => {
    api.testMailbox.mockResolvedValueOnce({ ok: true, waiting: 3 }).mockResolvedValueOnce({ ok: false, error: "The mailbox refused the user name or password." });
    render(<MailboxPanel />);
    fireEvent.click(await screen.findByRole("button", { name: "Test connection" }));
    expect(await screen.findByText(/3 unread/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));
    expect(await screen.findByText(/refused the user name/)).toBeInTheDocument();
  });
  it("survives hostile data", async () => {
    api.getMailbox.mockResolvedValue(null);
    render(<MailboxPanel />);
    expect(await screen.findByText("Mailbox connection")).toBeInTheDocument();
  });
});
