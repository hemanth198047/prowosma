// SIMULATED: the API is mocked. These tests check the retry settings in the automation builder; the retry rules are covered by AutomationFailureAndTriggersTest on the backend.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../hooks/useConfirm", () => ({ useConfirm: () => () => Promise.resolve(true) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title, action }) => <div><h1>{title}</h1>{action}</div> }));
vi.mock("../../api/client", () => ({ default: { get: vi.fn(() => Promise.resolve({ data: [] })), post: vi.fn() }, unwrapList: (r) => r?.data ?? [] }));
const api = vi.hoisted(() => Object.fromEntries(["getAutomations", "createAutomation", "updateAutomation", "deleteAutomation", "toggleAutomation", "testAutomation", "getApprovals", "createApproval", "respondApproval", "escalateApproval"].map((k) => [k, vi.fn()])));
vi.mock("../../api/automations", () => api);

import Automations from "../../pages/Automations";

beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getAutomations.mockResolvedValue([]); api.getApprovals.mockResolvedValue([]); api.createAutomation.mockResolvedValue({});
});

describe("Automation builder: retries", () => {
  it("lets the owner choose retries and shows the wait only when retries are on", async () => {
    render(<MemoryRouter><Automations /></MemoryRouter>);
    fireEvent.click(await screen.findByRole("button", { name: /New Automation/ }));
    const sel = await screen.findByLabelText("If a run fails, try again");
    expect(screen.queryByLabelText(/Minutes before the first retry/)).toBeNull();
    fireEvent.change(sel, { target: { value: "2" } });
    fireEvent.change(screen.getByLabelText(/Minutes before the first retry/), { target: { value: "10" } });
    expect(screen.getByText(/actions that already worked are not repeated/)).toBeInTheDocument();
    expect(sel).toHaveValue("2");
    expect(screen.getByLabelText(/Minutes before the first retry/)).toHaveValue(10);
  });
});
