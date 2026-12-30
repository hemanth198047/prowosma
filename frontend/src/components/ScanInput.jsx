import { useEffect, useRef, useState } from "react";

/**
 * One place to scan a code. A USB or Bluetooth scanner that types like a keyboard fills the box and presses Enter; on a phone or laptop the Camera button reads a barcode or QR code with the browser's own
 * BarcodeDetector (where the browser has one) and needs a secure (https) page and the person's permission. Nothing here is sent anywhere: the parent decides what a scanned code means.
 */
export default function ScanInput({ onScan, label = "Scan or type a code", disabled }) {
  const [text, setText] = useState("");
  const [cam, setCam] = useState(false);
  const [err, setErr] = useState("");
  const video = useRef(null);
  const supported = typeof window !== "undefined" && "BarcodeDetector" in window && !!navigator.mediaDevices?.getUserMedia;

  useEffect(() => {
    if (!cam) return undefined;
    let stop = false, stream = null, timer = null;
    (async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } });
        if (stop) { stream.getTracks().forEach((t) => t.stop()); return; }
        if (video.current) { video.current.srcObject = stream; await video.current.play?.(); }
        const det = new window.BarcodeDetector();
        let last = "", lastAt = 0;
        timer = setInterval(async () => {
          try {
            const found = await det.detect(video.current);
            const v = found?.[0]?.rawValue;
            if (v && (v !== last || Date.now() - lastAt > 2500)) { last = v; lastAt = Date.now(); onScan(v); }
          } catch { /* a frame that can't be read is skipped */ }
        }, 400);
      } catch (e) { setErr(e?.name === "NotAllowedError" ? "The camera was blocked. Allow it for this site in the browser, or type the code." : "The camera couldn't be started."); setCam(false); }
    })();
    return () => { stop = true; if (timer) clearInterval(timer); if (stream) stream.getTracks().forEach((t) => t.stop()); };
  }, [cam, onScan]);

  return <div className="scan-input">
    <form onSubmit={(e) => { e.preventDefault(); const v = text.trim(); if (v) { onScan(v); setText(""); } }}>
      <label>{label}<input aria-label={label} autoComplete="off" disabled={disabled} value={text} onChange={(e) => setText(e.target.value)} /></label>
      <button className="btn" type="submit" disabled={disabled}>Use code</button>
      {supported ? <button className="btn btn-secondary" type="button" aria-pressed={cam} onClick={() => { setErr(""); setCam(!cam); }}>{cam ? "Stop camera" : "Camera"}</button> : <span className="muted"> Camera scanning isn't available in this browser; a handheld scanner or typing works.</span>}
    </form>
    {cam && <video ref={video} muted playsInline aria-label="Camera view" style={{ maxWidth: 320 }} />}
    {err && <p role="alert">{err}</p>}
  </div>;
}
