/** Turns a rendered SVG element into a PNG blob. Browser only (needs Image and canvas); the pieces are injectable so it can be tested without them. */
export async function svgToPng(svgEl, { scale = 2, background = "#f8fafc", makeImage = () => new Image(), makeCanvas = () => document.createElement("canvas"), urlApi = URL } = {}) {
  const rect = svgEl.getBoundingClientRect();
  const w = Math.max(1, Math.round(rect.width)), h = Math.max(1, Math.round(rect.height));
  const clone = svgEl.cloneNode(true);
  clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
  clone.setAttribute("width", String(w)); clone.setAttribute("height", String(h));
  const url = urlApi.createObjectURL(new Blob([new XMLSerializer().serializeToString(clone)], { type: "image/svg+xml;charset=utf-8" }));
  try {
    const img = makeImage();
    await new Promise((resolve, reject) => { img.onload = resolve; img.onerror = () => reject(new Error("The picture could not be drawn.")); img.src = url; });
    const canvas = makeCanvas(); canvas.width = w * scale; canvas.height = h * scale;
    const ctx = canvas.getContext("2d"); ctx.fillStyle = background; ctx.fillRect(0, 0, canvas.width, canvas.height); ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
    return await new Promise((resolve, reject) => canvas.toBlob((b) => (b ? resolve(b) : reject(new Error("The picture could not be saved."))), "image/png"));
  } finally { urlApi.revokeObjectURL(url); }
}
