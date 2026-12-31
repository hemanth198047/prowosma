import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  vaultStatus: vi.fn(), vaultSecrets: vi.fn(), vaultCreateSecret: vi.fn(), vaultUpdateSecret: vi.fn(), vaultDeleteSecret: vi.fn(),
  vaultDestinations: vi.fn(), vaultCreateDestination: vi.fn(), vaultUpdateDestination: vi.fn(), vaultVerifyDestination: vi.fn(), vaultDeleteDestination: vi.fn(),
}));
vi.mock("../../api/automationVault", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import AutomationConnections from "../../components/automation/AutomationConnections";
import HttpActionFields from "../../components/automation/HttpActionFields";

const DEST = { id: "d1", name: "Partner API", host: "api.partner.test", port: 443, pathPrefix: "/hooks", methods: ["POST"], enabled: true, secretId: null };
const SECRET = { id: "s1", name: "Partner token", value: "••••••••", version: 1, lastUsedAt: null, allowedDestinationIds: [], rotationDue: true };

beforeEach(() => {
  vi.clearAllMocks();
  api.vaultStatus.mockResolvedValue({ encryptionActive: true, note: "" });
  api.vaultSecrets.mockResolvedValue([SECRET]); api.vaultDestinations.mockResolvedValue([DEST]);
});

describe("Automation connections", () => {
  it("shows secrets only as dots and flags one that is due for rotation", async () => {
    render(<AutomationConnections />);
    expect(await screen.findByText("Partner token", { selector: "td" })).toBeInTheDocument();
    expect(screen.getByText("••••••••")).toBeInTheDocument();
    expect(screen.getByText(/rotation due/)).toBeInTheDocument();
  });

  it("won't let a secret be stored when the platform has no encryption key", async () => {
    api.vaultStatus.mockResolvedValue({ encryptionActive: false, note: "The platform encryption key is not set, so secrets cannot be stored." });
    render(<AutomationConnections />);
    expect(await screen.findByRole("alert")).toHaveTextContent("encryption key is not set");
    fireEvent.change(screen.getAllByLabelText("Name")[1], { target: { value: "x" } });
    expect(screen.getByRole("button", { name: "Store secret" })).toBeDisabled();
  });

  it("approves a destination and rotates a secret without ever showing the old value", async () => {
    api.vaultCreateDestination.mockResolvedValue({}); api.vaultUpdateSecret.mockResolvedValue({});
    render(<AutomationConnections />);
    await screen.findByText("Approved destinations");
    fireEvent.change(screen.getAllByLabelText("Name")[0], { target: { value: "Billing" } });
    fireEvent.change(screen.getByLabelText(/Address/), { target: { value: "https://billing.test/hooks" } });
    fireEvent.click(screen.getByText("Approve destination"));
    await waitFor(() => expect(api.vaultCreateDestination).toHaveBeenCalledWith({ name: "Billing", url: "https://billing.test/hooks", methods: ["POST"] }));
    fireEvent.change(screen.getByLabelText("New value for Partner token"), { target: { value: "brand-new-secret-1" } });
    fireEvent.click(screen.getByText("Rotate"));
    await waitFor(() => expect(api.vaultUpdateSecret).toHaveBeenCalledWith("s1", { value: "brand-new-secret-1" }));
  });

  it("tells a non-admin plainly that the page is for admins", async () => {
    api.vaultStatus.mockRejectedValue({ response: { status: 403, data: { message: "Only admins." } } });
    render(<AutomationConnections />);
    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });
});

describe("HTTP action fields", () => {
  it("offers only approved destinations and has no place for headers or credentials", async () => {
    const onChange = vi.fn();
    render(<HttpActionFields config={{}} onChange={onChange} />);
    expect(await screen.findByText("Partner API (api.partner.test)")).toBeInTheDocument();
    expect(screen.queryByLabelText(/^(headers?|authorization|api key|token|password)/i)).toBeNull();
    fireEvent.change(screen.getByLabelText(/Destination/), { target: { value: "d1" } });
    expect(onChange).toHaveBeenCalledWith("destinationId", "d1");
  });

  it("says so when nothing is approved yet", async () => {
    api.vaultDestinations.mockResolvedValue([]);
    render(<HttpActionFields config={{}} onChange={() => {}} />);
    expect(await screen.findByRole("note")).toHaveTextContent("No destinations are approved yet");
  });
});
