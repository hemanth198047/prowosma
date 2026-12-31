import { useMemo, useState } from "react";
import { addSection, effectiveSections, layoutToSave, moveField, removeSection } from "../../utils/lcLayout";

/**
 * Arrange an object's form: drag a field onto a section (or use the buttons, for keyboard users), set the columns, name the sections.
 * It edits the definition passed in and reports the changed definition; saving the draft is a separate, explicit step.
 */
export default function FormLayoutDesigner({ definition, onChange }) {
  const objects = definition?.objects || [];
  const [objKey, setObjKey] = useState(objects[0]?.key || "");
  const obj = objects.find((o) => o.key === objKey) || objects[0];
  const sections = useMemo(() => effectiveSections(obj), [obj]);
  const [dragging, setDragging] = useState(null);
  if (!obj) return <p>Add an object first; then you can arrange its form here.</p>;
  const label = (k) => (obj.fields.find((f) => f.key === k)?.label || k);

  const commit = (next) => onChange({ ...definition, objects: objects.map((o) => (o.key === obj.key ? { ...o, layout: layoutToSave(next) } : o)) });
  const move = (key, s, i) => commit(moveField(sections, key, s, i));
  const drop = (ev, s, i) => { ev.preventDefault(); const key = ev.dataTransfer?.getData("text/plain") || dragging; setDragging(null); if (key) move(key, s, i); };

  return (
    <div className="crm-panel" aria-label="Form layout designer">
      <h4>Form layout</h4>
      <label>Object <select value={obj.key} onChange={(e) => setObjKey(e.target.value)}>{objects.map((o) => <option key={o.key} value={o.key}>{o.label || o.key}</option>)}</select></label>{" "}
      <button className="btn btn-secondary" type="button" onClick={() => commit(addSection(sections))}>Add a section</button>
      <p style={{ fontSize: 13 }}>Drag a field into a section, or use its buttons. Fields not placed in a section are shown after the sections.</p>
      {sections.map((s, si) => (
        <section key={si} aria-label={`Section ${s.title || si + 1}`} style={{ border: "1px dashed #94a3b8", borderRadius: 6, padding: 8, margin: "8px 0" }}
          onDragOver={(e) => e.preventDefault()} onDrop={(e) => drop(e, si, s.fields.length)}>
          {s.implicit
            ? <strong>{s.title || "Fields"}</strong>
            : <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
              <input aria-label={`Title of section ${si + 1}`} value={s.title} maxLength={80} onChange={(e) => commit(sections.map((x, i) => (i === si ? { ...x, title: e.target.value } : x)))} />
              <label>Columns <select value={s.columns} onChange={(e) => commit(sections.map((x, i) => (i === si ? { ...x, columns: Number(e.target.value) } : x)))}>{[1, 2, 3].map((n) => <option key={n} value={n}>{n}</option>)}</select></label>
              <button className="btn btn-secondary" type="button" onClick={() => commit(removeSection(sections, si))}>Remove section</button>
            </div>}
          <ul style={{ listStyle: "none", padding: 0, display: "grid", gridTemplateColumns: `repeat(${s.columns}, 1fr)`, gap: 6 }}>
            {s.fields.map((k, fi) => (
              <li key={k} draggable onDragStart={(e) => { setDragging(k); e.dataTransfer?.setData("text/plain", k); }} onDragOver={(e) => e.preventDefault()} onDrop={(e) => { e.stopPropagation(); drop(e, si, fi); }}
                style={{ border: "1px solid #cbd5e1", borderRadius: 4, padding: "4px 6px", background: dragging === k ? "#e0e7ff" : "#fff", cursor: "grab" }}>
                <span>{label(k)}</span>{" "}
                <button type="button" className="btn btn-secondary" aria-label={`Move ${label(k)} up`} disabled={fi === 0} onClick={() => move(k, si, fi - 1)}>↑</button>
                <button type="button" className="btn btn-secondary" aria-label={`Move ${label(k)} down`} disabled={fi === s.fields.length - 1} onClick={() => move(k, si, fi + 1)}>↓</button>
                <select aria-label={`Move ${label(k)} to section`} value={si} onChange={(e) => move(k, Number(e.target.value), sections[Number(e.target.value)].fields.length)}>{sections.map((x, i) => <option key={i} value={i}>{x.title || `Section ${i + 1}`}</option>)}</select>
              </li>
            ))}
          </ul>
          {s.fields.length === 0 && <p style={{ fontSize: 13, opacity: 0.7 }}>Empty. Drop a field here.</p>}
        </section>
      ))}
    </div>
  );
}
