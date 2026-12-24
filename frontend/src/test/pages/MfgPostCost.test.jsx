import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ops = vi.hoisted(() => ({ mfOrder: vi.fn(), mfOrderAct: vi.fn() }));
vi.mock("../../api/ops", () => ops);
import { OrderDetail } from "../../pages/ManufacturingPage";

const done = { id: "o1", number: "MO-1", quantity: "10", productItemId: "W", status: "DONE", components: [], workOrders: [], costing: {} };
beforeEach(() => { vi.clearAllMocks(); ops.mfOrderAct.mockResolvedValue({}); });

describe("Production order: post cost to accounting", () => {
  it("offers the button on a completed, unposted order and calls the post action", async () => {
    ops.mfOrder.mockResolvedValue(done);
    render(<OrderDetail id="o1" manager close={() => {}} />);
    fireEvent.click(await screen.findByRole("button", { name: "Post cost to accounting" }));
    await waitFor(() => expect(ops.mfOrderAct).toHaveBeenCalledWith("o1", "post"));
  });
  it("shows the journal instead once posted, and nothing for a running order or a non-manager", async () => {
    ops.mfOrder.mockResolvedValue({ ...done, postedEntryId: "e1", postedEntryLabel: "JE-7" });
    const { unmount } = render(<OrderDetail id="o1" manager close={() => {}} />);
    expect(await screen.findByText(/JE-7/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Post cost to accounting" })).toBeNull();
    unmount();
    ops.mfOrder.mockResolvedValue(done);
    render(<OrderDetail id="o1" manager={false} close={() => {}} />);
    await screen.findByText(/MO-1/);
    expect(screen.queryByRole("button", { name: "Post cost to accounting" })).toBeNull();
  });
});
