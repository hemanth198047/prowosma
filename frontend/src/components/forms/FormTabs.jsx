import "../../styles/pages/task-form.css";

/** Tab bar for the compact forms; a dot marks a tab that holds something other than the defaults. */
export default function FormTabs({ id, label, tabs, tab, setTab, dots = {} }) {
  return (
    <div className="tf-tabs" role="tablist" aria-label={label}>
      {tabs.map(([k, l]) => (
        <button key={k} type="button" role="tab" id={`${id}-tab-${k}`} aria-selected={tab === k} aria-controls={`${id}-panel-${k}`} className={"tf-tab" + (tab === k ? " on" : "")} onClick={() => setTab(k)}>
          {l}{dots[k] ? <span className="tf-dot" title="Has values" aria-label="has values" /> : null}
        </button>
      ))}
    </div>
  );
}

/** One tab's content. All panels stay mounted (just hidden) so nothing typed is lost when switching. */
export function FormPanel({ id, name, tab, children }) {
  return <div id={`${id}-panel-${name}`} role="tabpanel" aria-labelledby={`${id}-tab-${name}`} hidden={tab !== name}>{children}</div>;
}
