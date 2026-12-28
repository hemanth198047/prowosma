import { Component } from "react";
import { reportClientError } from "../../utils/reportError";

/**
 * Keeps one part of a page from taking the whole page down. If this part fails to draw, the rest stays usable and this part shows a short
 * note with a "Try again". The problem is reported to the server like any other. Use around anything that is extra to the page's main job
 * (side panels, suggestions, statistics, connection dialogs).
 */
export default class SafeSection extends Component {
  constructor(props) { super(props); this.state = { error: null }; }
  static getDerivedStateFromError(error) { return { error }; }
  componentDidCatch(error) { reportClientError(error, `section:${this.props.name || "part"}`); }
  render() {
    if (!this.state.error) return this.props.children;
    if (this.props.quiet) return null;
    return (
      <div role="status" className="uma-note" style={{ margin: "8px 0", fontSize: 13 }}>
        {this.props.label || "This part couldn't be shown."}{" "}
        <button type="button" className="btn-secondary" onClick={() => this.setState({ error: null })}>Try again</button>
      </div>
    );
  }
}
