import { useState } from 'react';

// Each row of the miniature dataset. A cell is either a plain string or { v, issue }
// where `issue` is the key of a problem defined in ISSUES below.
const COLUMNS = ['patient_id', 'age', 'sex', 'visit_date', 'weight_kg', 'email'];

const ROWS = [
  ['P-001', '34', 'F', '2023-03-02', '61.5', 'a.nikou@mail.org'],
  ['P-002', { v: '', issue: 'missing' }, 'M', '2023-03-04', '82.0', { v: 'g.pappas@mail.org', issue: 'pii' }],
  ['P-003', '29', 'F', { v: '04/03/2023', issue: 'format' }, '58.2', 'e.dim@mail.org'],
  ['P-003', '29', 'F', { v: '04/03/2023', issue: 'format' }, '58.2', 'e.dim@mail.org'],
  ['P-004', { v: '212', issue: 'outlier' }, 'M', '2023-03-09', '77.4', 'k.stav@mail.org'],
  ['P-005', '41', 'F', '2023-03-11', { v: '-5', issue: 'invalid' }, 'm.alex@mail.org'],
];

// Indexes of rows that are exact duplicates (highlighted as a whole row)
const DUPLICATE_ROWS = [3];

const ISSUES = {
  missing: { label: 'Missing value', text: 'An empty age cell makes the record incomplete.' },
  format: { label: 'Inconsistent format', text: 'Dates mix YYYY-MM-DD and DD/MM/YYYY styles.' },
  outlier: { label: 'Outlier', text: 'An age of 212 is far outside any plausible range.' },
  invalid: { label: 'Invalid value', text: 'A negative weight cannot be a real measurement.' },
  pii: { label: 'Privacy risk', text: 'A direct personal email is exposed in a research file.' },
  duplicate: { label: 'Duplicate', text: 'Row 4 repeats row 3 exactly (same patient_id).' },
};

export default function DatasetMock() {
  // `active` holds the issue key the user is hovering/focusing; null means "no highlight"
  const [active, setActive] = useState(null);
  // `revealed` toggles between the "looks fine" view and the "hidden problems" view
  const [revealed, setRevealed] = useState(false);

  return (
    <div className="ov-panel ov-mock">
      <div className="ov-panel-head">
        <span className="ov-mono">sample_clinical.csv · 6 rows (illustrative)</span>
        <button
          type="button"
          className={`ov-toggle ${revealed ? 'is-on' : ''}`}
          onClick={() => setRevealed((r) => !r)}
          aria-pressed={revealed}
        >
          <span className="ov-toggle-dot" aria-hidden="true" />
          {revealed ? 'Hidden problems shown' : 'Reveal hidden problems'}
        </button>
      </div>

      <div className="ov-table-scroll">
        <table className="ov-mini-table">
          <thead>
            <tr>
              <th aria-label="Row number">#</th>
              {COLUMNS.map((c) => (
                <th key={c}>{c}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {ROWS.map((row, r) => {
              const isDup = revealed && DUPLICATE_ROWS.includes(r);
              return (
                <tr
                  key={r}
                  className={isDup ? 'is-duplicate' : ''}
                  onMouseEnter={() => isDup && setActive('duplicate')}
                  onMouseLeave={() => setActive(null)}
                >
                  <td className="ov-row-no">{r + 1}</td>
                  {row.map((cell, c) => {
                    const issue = typeof cell === 'object' ? cell.issue : null;
                    const value = typeof cell === 'object' ? cell.v : cell;
                    const flagged = revealed && issue;
                    return (
                      <td
                        key={c}
                        className={flagged ? `is-flagged is-${issue}` : ''}
                        tabIndex={flagged ? 0 : undefined}
                        onMouseEnter={() => flagged && setActive(issue)}
                        onMouseLeave={() => setActive(null)}
                        onFocus={() => flagged && setActive(issue)}
                        onBlur={() => setActive(null)}
                      >
                        {value === '' ? <span className="ov-null">null</span> : value}
                      </td>
                    );
                  })}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      {/* Explanation strip: shows what the hovered cell means */}
      <div className="ov-mock-note" aria-live="polite">
        {!revealed && (
          <p>At first glance this table looks perfectly usable. Press the button to see what is hiding inside.</p>
        )}
        {revealed && !active && <p>Hover or focus a highlighted cell to see what is wrong with it.</p>}
        {revealed && active && (
          <p>
            <strong className={`ov-tag is-${active}`}>{ISSUES[active].label}</strong>
            {ISSUES[active].text}
          </p>
        )}
      </div>

      {revealed && (
        <ul className="ov-legend">
          {Object.entries(ISSUES).map(([key, item]) => (
            <li key={key}>
              <span className={`ov-swatch is-${key}`} aria-hidden="true" />
              {item.label}
            </li>
          ))}
          <li>
            <span className="ov-swatch is-meta" aria-hidden="true" />
            Missing metadata: no unit for weight_kg, no description for any column
          </li>
          <li>
            <span className="ov-swatch is-contradiction" aria-hidden="true" />
            Contradictions: relationships between columns can also be inconsistent
          </li>
        </ul>
      )}
    </div>
  );
}
