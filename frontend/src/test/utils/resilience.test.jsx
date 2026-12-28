import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, fireEvent, waitFor, act } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { loadWithRetry } from "../../utils/lazyWithRetry";
import { shouldRetryRead } from "../../api/client";
import PageErrorBoundary from "../../components/PageErrorBoundary";
import SafeSection from "../../components/ui/SafeSection";

describe("loading a page file", () => {
  it("tries again after a dropped connection and succeeds without reloading", async () => {
    const factory = vi.fn().mockRejectedValueOnce(new TypeError("Failed to fetch dynamically imported module: /assets/x.js")).mockResolvedValue({ default: "page" });
    const giveUp = vi.fn();
    await expect(loadWithRetry(factory, { delayMs: 1, onGiveUp: giveUp })).resolves.toEqual({ default: "page" });
    expect(factory).toHaveBeenCalledTimes(2);
    expect(giveUp).not.toHaveBeenCalled();
  });
  it("reloads onto the new build only after every attempt failed", async () => {
    const factory = vi.fn().mockRejectedValue(new TypeError("Failed to fetch dynamically imported module"));
    const giveUp = vi.fn();
    await expect(loadWithRetry(factory, { delayMs: 1, onGiveUp: giveUp })).rejects.toThrow();
    expect(factory).toHaveBeenCalledTimes(3);
    expect(giveUp).toHaveBeenCalledTimes(1);
  });
  it("treats a file that loaded without a page in it (a cancelled preload) as a failed load, not a success", async () => {
    const factory = vi.fn().mockResolvedValueOnce(undefined).mockResolvedValueOnce({}).mockResolvedValue({ default: "page" });
    await expect(loadWithRetry(factory, { delayMs: 1, onGiveUp: vi.fn() })).resolves.toEqual({ default: "page" });
    expect(factory).toHaveBeenCalledTimes(3);
  });
  it("does not retry a real error in the page's own code", async () => {
    const factory = vi.fn().mockRejectedValue(new ReferenceError("x is not defined"));
    await expect(loadWithRetry(factory, { delayMs: 1 })).rejects.toThrow("x is not defined");
    expect(factory).toHaveBeenCalledTimes(1);
  });
});

describe("which failed requests are tried again", () => {
  const err = (over) => ({ config: { method: "get" }, ...over });
  it("retries a read that got no answer or a restarting server", () => {
    expect(shouldRetryRead(err({ code: "ERR_NETWORK", message: "Network Error" }))).toBe(true);
    for (const status of [502, 503, 504]) expect(shouldRetryRead(err({ response: { status } }))).toBe(true);
  });
  it("never retries a write, a refusal, or a request that opted out", () => {
    expect(shouldRetryRead({ config: { method: "post" }, code: "ERR_NETWORK", message: "Network Error" })).toBe(false);
    for (const status of [400, 401, 403, 404, 409, 429, 500]) expect(shouldRetryRead(err({ response: { status } }))).toBe(false);
    expect(shouldRetryRead({ config: { method: "get", _noRetry: true }, code: "ERR_NETWORK", message: "Network Error" })).toBe(false);
  });
});

function Boom({ times, counter }) { counter.n += 1; if (counter.n <= times) throw new Error("boom"); return <p>fine</p>; }

describe("a page that crashes", () => {
  beforeEach(() => { vi.spyOn(console, "error").mockImplementation(() => {}); });
  afterEach(() => { vi.restoreAllMocks(); });
  it("is drawn once more by itself, and a one-off crash is invisible", async () => {
    const state = { fail: true };
    const Once = () => { if (state.fail) { state.fail = false; throw new Error("boom"); } return <p>fine</p>; };
    render(<MemoryRouter><PageErrorBoundary resetKey="/a"><Once /></PageErrorBoundary></MemoryRouter>);
    expect(await screen.findByText("fine", {}, { timeout: 2000 })).toBeInTheDocument();
  });
  it("shows the problem, the technical line and a copy button when it crashes again", async () => {
    const counter = { n: 0 };
    render(<MemoryRouter><PageErrorBoundary resetKey="/a"><Boom times={99} counter={counter} /></PageErrorBoundary></MemoryRouter>);
    expect(await screen.findByText("This page ran into a problem.", {}, { timeout: 2000 })).toBeInTheDocument();
    await act(async () => { await new Promise((r) => setTimeout(r, 600)); });
    expect(screen.getByText(/boom/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Copy details for support" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Reload Prowosma" })).toBeInTheDocument();
  });
});

describe("a part of a page that crashes", () => {
  beforeEach(() => { vi.spyOn(console, "error").mockImplementation(() => {}); });
  afterEach(() => { vi.restoreAllMocks(); });
  it("leaves the rest of the page alone and offers to try again", () => {
    const state = { fail: true };
    const Flaky = () => { if (state.fail) throw new Error("boom"); return <p>fine</p>; };
    render(<div><SafeSection label="Panel failed"><Flaky /></SafeSection><p>rest of page</p></div>);
    expect(screen.getByText("rest of page")).toBeInTheDocument();
    expect(screen.getByText(/Panel failed/)).toBeInTheDocument();
    state.fail = false;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(screen.getByText("fine")).toBeInTheDocument();
  });
  it("can stay silent", () => {
    render(<div><SafeSection quiet><Boom times={9} counter={{ n: 0 }} /></SafeSection><p>rest</p></div>);
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });
});
