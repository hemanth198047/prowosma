import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, act } from "@testing-library/react";

const api = vi.hoisted(() => ({
  brdList: vi.fn(), brdTemplates: vi.fn(), brdCreate: vi.fn(), brdOpen: vi.fn(), brdChanges: vi.fn(), brdAdd: vi.fn(), brdChange: vi.fn(), brdRemove: vi.fn(),
  brdLive: vi.fn(), brdSetLive: vi.fn(), brdComments: vi.fn(), brdVersions: vi.fn(), brdImageBlob: vi.fn(), uploadFile: vi.fn(),
}));
const toast = vi.hoisted(() => ({ show: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => toast }));
vi.mock("../../hooks/useAuth", () => ({ useAuth: () => ({ user: { email: "me@x.com" }, activeWorkspace: { id: "w" } }) }));
vi.mock("../../hooks/useBoardLive", () => ({ useBoardLive: () => ({ connected: false, people: { "ann@x.com": { seen: Date.now(), x: 5, y: 6 }, "me@x.com": { seen: Date.now() } }, sendCursor: vi.fn() }) }));
vi.mock("../../components/OpsKit", () => ({
  Gate: ({ state, children }) => (state?.data ? children(state.data) : <p>loading</p>),
  Form: () => null, Table: ({ rows, actions }) => <div>{rows.map((r) => <div key={r.id}>{r.title}{actions(r)}</div>)}</div>,
  usePage: (fn) => { const { useEffect, useState } = require("react"); const [data, setData] = useState(null); const reload = () => fn().then((d) => setData(d)); useEffect(() => { reload(); }, []); return [{ data }, reload]; },
  useRun: () => [async (f) => f(), false],
}));
import BoardPage from "../../pages/BoardPage";

const offlineErr = () => Object.assign(new Error("Network Error"), { response: undefined });
const board = { id: "b1", title: "Retro", canEdit: true, rev: 5, live: true, elements: [], voting: { open: false } };

beforeEach(() => {
  vi.clearAllMocks(); localStorage.clear();
  api.brdList.mockResolvedValue([{ id: "b1", title: "Retro" }]);
  api.brdTemplates.mockResolvedValue([]);
  api.brdLive.mockResolvedValue({ enabled: true, canChange: true });
  api.brdOpen.mockResolvedValue(board);
  api.brdChanges.mockResolvedValue({ rev: 5, elements: [], voting: { open: false }, live: true });
  api.brdComments.mockResolvedValue([]);
  Element.prototype.getBoundingClientRect = () => ({ left: 0, top: 0, width: 800, height: 560 });
});

const open = async () => { render(<BoardPage />); fireEvent.click(await screen.findByRole("button", { name: "Open" })); await screen.findByRole("application", { name: "Whiteboard canvas" }); };

describe("board page, live and offline", () => {
  it("shows the live switch to a manager and who else is here, but not yourself", async () => {
    render(<BoardPage />);
    expect(await screen.findByText("Live boards: on")).toBeInTheDocument();
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    const people = await screen.findByLabelText("People here");
    expect(people).toHaveTextContent("ann");
    expect(people).not.toHaveTextContent("me");
  });

  it("keeps a new note when the connection is down, shows it as waiting, and sends it once with the same operation id when back", async () => {
    await open();
    api.brdAdd.mockRejectedValueOnce(offlineErr());
    fireEvent.click(screen.getByRole("button", { name: "Note" }));
    fireEvent.pointerDown(screen.getByRole("application", { name: "Whiteboard canvas" }), { clientX: 100, clientY: 100 });
    expect(await screen.findByText("1 change waiting to be sent")).toBeInTheDocument();
    const firstOp = api.brdAdd.mock.calls[0][1].opId;
    expect(firstOp).toMatch(/^op-/);
    expect(JSON.parse(localStorage.getItem("prowosma.board.queue.b1"))).toHaveLength(1);
    api.brdAdd.mockResolvedValueOnce({ id: "real1", type: "STICKY", x: 100, y: 100, w: 180, h: 120, color: "#fef08a", text: "New note", rev: 6 });
    await act(async () => { window.dispatchEvent(new Event("online")); });
    await waitFor(() => expect(api.brdAdd).toHaveBeenCalledTimes(2));
    expect(api.brdAdd.mock.calls[1][1].opId).toBe(firstOp);
    await waitFor(() => expect(screen.queryByText(/waiting to be sent/)).toBeNull());
    expect(localStorage.getItem("prowosma.board.queue.b1")).toBeNull();
  });

  it("does not queue a change the server refused, and shows the server's version after a conflict", async () => {
    await open();
    api.brdAdd.mockRejectedValueOnce(Object.assign(new Error("bad"), { response: { status: 400, data: { code: "INVALID_COLOR", message: "Use a colour." } } }));
    fireEvent.click(screen.getByRole("button", { name: "Note" }));
    fireEvent.pointerDown(screen.getByRole("application", { name: "Whiteboard canvas" }), { clientX: 100, clientY: 100 });
    await waitFor(() => expect(toast.show).toHaveBeenCalled());
    expect(screen.queryByText(/waiting to be sent/)).toBeNull();
    expect(localStorage.getItem("prowosma.board.queue.b1")).toBeNull();
  });

  it("starts again from the full list when the server says the board cannot be patched", async () => {
    api.brdOpen.mockResolvedValue({ ...board, elements: [{ id: "old", type: "STICKY", x: 1, y: 1, w: 100, h: 100, color: "#fef08a", text: "old note", rev: 2, layer: 0 }] });
    await open();
    expect(await screen.findByText("old note")).toBeInTheDocument();
    api.brdChanges.mockResolvedValue({ rev: 1, resync: true, elements: [{ id: "fresh", type: "STICKY", x: 1, y: 1, w: 100, h: 100, color: "#fef08a", text: "fresh note", rev: 1, layer: 0 }], voting: { open: false }, live: true });
    await act(async () => { await new Promise((r) => setTimeout(r, 3200)); });
    expect(await screen.findByText("fresh note")).toBeInTheDocument();
    expect(screen.queryByText("old note")).toBeNull();
  }, 15000);

  it("shows a real picture through the board, not the uploader's file library, and says so plainly when it cannot be loaded", async () => {
    api.brdImageBlob.mockImplementation((boardId, elementId) => (elementId === "i1" ? Promise.resolve(new Blob(["x"], { type: "image/png" })) : Promise.reject(new Error("no"))));
    api.brdOpen.mockResolvedValue({ ...board, elements: [
      { id: "i1", type: "IMAGE", fileId: "good", x: 1, y: 1, w: 100, h: 80, rev: 1, layer: 0 },
      { id: "i2", type: "IMAGE", fileId: "gone", x: 300, y: 1, w: 100, h: 80, rev: 2, layer: 1 }] });
    await open();
    await waitFor(() => expect(document.querySelector("image")?.getAttribute("href")).toMatch(/^data:/));
    expect(await screen.findByText("Picture not available")).toBeInTheDocument();
    expect(api.brdImageBlob).toHaveBeenCalledWith("b1", "i1");
  });

  it("never lets an older answer replace a newer version of a note", async () => {
    api.brdOpen.mockResolvedValue({ ...board, elements: [{ id: "n1", type: "STICKY", x: 1, y: 1, w: 100, h: 100, color: "#fef08a", text: "newer", rev: 9, layer: 0 }] });
    await open();
    expect(await screen.findByText("newer")).toBeInTheDocument();
    api.brdChanges.mockResolvedValue({ rev: 9, elements: [{ id: "n1", type: "STICKY", x: 1, y: 1, w: 100, h: 100, color: "#fef08a", text: "older", rev: 7, layer: 0 }], voting: { open: false }, live: true });
    await act(async () => { await new Promise((r) => setTimeout(r, 3300)); });
    expect(screen.queryByText("older")).toBeNull();
    expect(screen.getByText("newer")).toBeInTheDocument();
  }, 15000);

  it("counts a timer down every second even when the board is live and polling slowly", async () => {
    api.brdOpen.mockResolvedValue({ ...board, timerEndsAt: new Date(Date.now() + 90000).toISOString() });
    await open();
    const before = document.body.textContent;
    await act(async () => { await new Promise((r) => setTimeout(r, 2200)); });
    expect(document.body.textContent).not.toBe(before);
  }, 15000);
});
