import { useState } from 'react';
import { Link } from 'react-router-dom';

// Illustrative columns the AI "suggests" for a tiny example CSV
const FIELDS = [
  { name: 'patient_id', type: 'string', note: 'unique identifier' },
  { name: 'age', type: 'integer', note: 'range 0 to 120' },
  { name: 'visit_date', type: 'string', note: 'format: date' },
  { name: 'weight_kg', type: 'number', note: 'minimum 0' },
];

const STEPS = [
  { title: 'Upload a CSV', text: 'No maDMP yet? Just provide the dataset.' },
  { title: 'AI suggests a schema', text: 'The agent proposes a payload_schema: column types, bounds and formats.' },
  { title: 'You review and edit', text: 'Mark fields as required, change types, or edit the raw JSON yourself.' },
  { title: 'Download the maDMP', text: 'Export a maDMP JSON and reuse it in the Quality Inspector.' },
];

export default function MadmpGenerator() {
  // `required` is the list of field names the user marked as required (the interactive part)
  const [required, setRequired] = useState(['patient_id']);

  const toggle = (name) => {
    setRequired((prev) => (prev.includes(name) ? prev.filter((n) => n !== name) : [...prev, name]));
  };

  // Build the JSON that is displayed, from the current state
  const properties = {};
  FIELDS.forEach((f) => {
    properties[f.name] = { type: f.type };
  });
  const preview = JSON.stringify({ type: 'object', required, properties }, null, 2);

  return (
    <div className="ov-madmp">
      <ol className="ov-madmp-steps">
        {STEPS.map((s, i) => (
          <li key={s.title}>
            <span className="ov-madmp-no">{i + 1}</span>
            <div>
              <strong>{s.title}</strong>
              <p>{s.text}</p>
            </div>
          </li>
        ))}
        <li className="ov-madmp-cta">
          <Link to="/datasets/upload" className="ov-btn ov-btn--primary">
            Generate a draft maDMP <span aria-hidden="true">→</span>
          </Link>
        </li>
      </ol>

      <div className="ov-panel ov-madmp-demo">
        <div className="ov-panel-head">
          <span className="ov-mono">human-in-the-loop · illustrative example</span>
        </div>
        <div className="ov-madmp-body">
          <div>
            <span className="ov-side-title">Suggested fields</span>
            <ul className="ov-fields">
              {FIELDS.map((f) => (
                <li key={f.name}>
                  <label>
                    <input
                      type="checkbox"
                      checked={required.includes(f.name)}
                      onChange={() => toggle(f.name)}
                    />
                    <span className="ov-field-name">{f.name}</span>
                    <span className="ov-chip">{f.type}</span>
                    <span className="ov-field-note">{f.note}</span>
                  </label>
                </li>
              ))}
            </ul>
            <p className="ov-hint">Tick a field to make it required and watch the JSON change.</p>
          </div>
          <pre className="ov-code" aria-label="Generated payload schema preview">
            {preview}
          </pre>
        </div>
      </div>
    </div>
  );
}
