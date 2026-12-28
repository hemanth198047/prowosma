import { Component } from "react";
import { Link } from "react-router-dom";
import { currentVersion, freshReload, isChunkLoadError, reloadOnce } from "../utils/staleApp";
import { reportClientError } from "../utils/reportError";

/**
 * Wraps the page area only. If one page crashes, the menu, the top bar and every other page keep working: the person sees what happened,
 * can try the page again or go back to the dashboard, and the crash is reported to the server. (Without this, one broken page showed
 * "Something went wrong" for the whole application.) Pass `resetKey` (the current path) so moving to another page clears the error.
 */
export default class PageErrorBoundary extends Component {
  constructor(props) { super(props); this.state = { error: null }; this.retriedFor = null; }
  static getDerivedStateFromError(error) { return { error }; }
  componentDidCatch(error) {
    if (isChunkLoadError(error)) { reloadOnce(); return; }  // a file of an older version is gone: load the new version by itself
    reportClientError(error, "page");
    // A crash is often a one-off (data that arrived half-way, a browser extension touching the page). Draw the page once more by itself before
    // showing the error; only a crash that happens again is shown. Once per page, so it can never loop.
    if (this.retriedFor !== this.props.resetKey) {
      this.retriedFor = this.props.resetKey;
      this.retryTimer = setTimeout(() => this.setState({ error: null }), 250);
    }
  }
  componentWillUnmount() { clearTimeout(this.retryTimer); }
  componentDidUpdate(prev) {
    if (this.state.error && prev.resetKey !== this.props.resetKey) this.setState({ error: null });
  }
  render() {
    const { error } = this.state;
    if (!error) return this.props.children;
    const outdated = isChunkLoadError(error);
    return (
      <div className="empty-state" role="alert" style={{ padding: 32, textAlign: "center" }}>
        <h2>{outdated ? "Prowosma was updated." : "This page ran into a problem."}</h2>
        <p style={{ color: "#666", maxWidth: 460, margin: "8px auto 16px" }}>
          {outdated ? "Loading the new version… If nothing happens in a few seconds, press Reload Prowosma." : "The rest of the app still works. Try the page again, or go back to the dashboard. The problem has been reported."}
        </p>
        {!outdated && (
          <div style={{ color: "#888", fontSize: 12, margin: "0 auto 14px", maxWidth: 520 }}>
            <code style={{ display: "block", wordBreak: "break-word" }}>{`${String(error?.message || error).slice(0, 300)} · ${currentVersion()} · ${window.location.pathname}`}</code>
            <button type="button" className="btn-secondary" style={{ marginTop: 6 }} onClick={() => { try { navigator.clipboard?.writeText(`${error?.message || error}\n${String(error?.stack || "").slice(0, 1500)}\n${currentVersion()} ${window.location.href} ${navigator.userAgent}`); } catch { /* clipboard blocked */ } }}>Copy details for support</button>
          </div>
        )}
        <div style={{ display: "flex", gap: 10, justifyContent: "center", flexWrap: "wrap" }}>
          <button type="button" className="btn-primary" onClick={() => (outdated ? freshReload() : this.setState({ error: null }))}>Try again</button>
          <button type="button" className="btn-secondary" onClick={freshReload}>Reload Prowosma</button>
          <Link to="/" className="btn-secondary" style={{ textDecoration: "none" }}>Go to dashboard</Link>
        </div>
      </div>
    );
  }
}
