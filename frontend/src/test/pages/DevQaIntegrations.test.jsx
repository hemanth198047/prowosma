import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  dqMe: vi.fn(), dqProjects: vi.fn(), dqEnvs: vi.fn(), dqCi: vi.fn(), dqSaveCi: vi.fn(), dqSyncCi: vi.fn(), dqUnlinkCi: vi.fn(), dqBuilds: vi.fn(), dqDeploys: vi.fn(), dqRuns: vi.fn(), dqCases: vi.fn(), dqImportPlaywright: vi.fn(),
}));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import DevQaPage from "../../pages/DevQaPage";

beforeEach(() => {
  vi.clearAllMocks();
  api.dqMe.mockResolvedValue({ manager: true });
  api.dqProjects.mockResolvedValue([{ id: "p1", key: "SH", name: "Shop" }]);
  for (const k of ["dqEnvs", "dqBuilds", "dqDeploys", "dqCases"]) api[k].mockResolvedValue([]);
  api.dqRuns.mockResolvedValue([{ id: "r1", name: "Nightly", status: "RUNNING", results: [{ caseId: "c1", key: "TC-1", title: "Pay", result: "NOT_RUN" }], counts: {} }]);
  api.dqCi.mockResolvedValue({ linked: false, note: "No CI connection yet." });
});

describe("Development and quality: GitHub read-only link and Playwright import", () => {
  it("links a repository, then reads builds and reports the counts", async () => {
    api.dqSaveCi.mockResolvedValue({}); api.dqSyncCi.mockResolvedValue({ created: 3, updated: 1, skipped: 2 });
    render(<DevQaPage />);
    fireEvent.click(await screen.findByRole("tab", { name: /Builds/ }));
    expect(await screen.findByText(/No CI connection yet/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText(/Repository \(owner\/name\)/), { target: { value: "acme/shop" } });
    fireEvent.change(screen.getByLabelText(/Approved destination id/), { target: { value: "d1" } });
    fireEvent.click(screen.getByRole("button", { name: "Link" }));
    await waitFor(() => expect(api.dqSaveCi).toHaveBeenCalledWith({ repo: "acme/shop", destinationId: "d1", projectId: "p1", provider: "GITHUB" }));
    api.dqCi.mockResolvedValue({ linked: true, repo: "acme/shop" });
    fireEvent.click(await screen.findByRole("tab", { name: /Test runs/ }));
    fireEvent.click(await screen.findByRole("tab", { name: /Builds/ }));
    fireEvent.click(await screen.findByRole("button", { name: "Read latest builds" }));
    await waitFor(() => expect(api.dqSyncCi).toHaveBeenCalledWith("p1"));
    expect((await screen.findByRole("status")).textContent).toContain("3 new, 1 updated, 2 not recorded");
  });

  it("imports a Playwright report into an open run and shows what matched", async () => {
    api.dqImportPlaywright.mockResolvedValue({ pass: 2, fail: 1, skipped: 0, unmatched: ["x"], notInThisRun: [], note: "Prowosma did not run any browser test." });
    render(<DevQaPage />);
    fireEvent.click(await screen.findByRole("tab", { name: /Test runs/ }));
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    fireEvent.change(await screen.findByLabelText("Playwright JSON report"), { target: { value: "{\"suites\":[]}" } });
    fireEvent.click(screen.getByRole("button", { name: "Import results" }));
    await waitFor(() => expect(api.dqImportPlaywright).toHaveBeenCalledWith("r1", "{\"suites\":[]}"));
    expect((await screen.findByRole("status")).textContent).toContain("2 passed, 1 failed");
  });

  it("shows the refusal when a report cannot be imported", async () => {
    api.dqImportPlaywright.mockRejectedValue({ response: { data: { message: "This does not look like a Playwright JSON report." } } });
    render(<DevQaPage />);
    fireEvent.click(await screen.findByRole("tab", { name: /Test runs/ }));
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    fireEvent.change(await screen.findByLabelText("Playwright JSON report"), { target: { value: "oops" } });
    fireEvent.click(screen.getByRole("button", { name: "Import results" }));
    expect((await screen.findByRole("alert")).textContent).toContain("does not look like");
  });
});
