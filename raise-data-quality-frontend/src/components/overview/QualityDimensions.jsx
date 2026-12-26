import { useState } from 'react';

// The six data quality dimensions assessed by the application
const DIMENSIONS = [
  { key: 'completeness', label: 'Completeness', tone: 'plan', text: 'Are values present, or hidden behind nulls and placeholder tokens?' },
  { key: 'validity', label: 'Validity', tone: 'verified', text: 'Do values respect types, formats, ranges and allowed categories?' },
  { key: 'uniqueness', label: 'Uniqueness', tone: 'investigate', text: 'Are records and identifiers free of unintended duplicates?' },
  { key: 'consistency', label: 'Consistency', tone: 'plan', text: 'Do columns agree with each other and with the declared schema?' },
  { key: 'plausibility', label: 'Plausibility', tone: 'anomaly', text: 'Are values believable in the real world, not just well formed?' },
  { key: 'privacy', label: 'Privacy / PII', tone: 'anomaly', text: 'Is personal information exposed, or contradicting the maDMP?' },
];

const CENTER = 120;
const RADIUS = 86;

// Converts an index (0-5) into x/y coordinates on a circle: 6 points, 60 degrees apart
function pointFor(index, radius) {
  const angle = (Math.PI * 2 * index) / DIMENSIONS.length - Math.PI / 2;
  return { x: CENTER + Math.cos(angle) * radius, y: CENTER + Math.sin(angle) * radius };
}

export default function QualityDimensions() {
  const [active, setActive] = useState(0);
  const current = DIMENSIONS[active];

  // Points of the outer hexagon, joined into an SVG "points" string
  const hexagon = DIMENSIONS.map((_, i) => {
    const p = pointFor(i, RADIUS);
    return `${p.x.toFixed(1)},${p.y.toFixed(1)}`;
  }).join(' ');

  return (
    <div className="ov-dims">
      <svg viewBox="0 0 240 240" className="ov-hex" role="img" aria-label="Six data quality dimensions arranged as a hexagon">
        <polygon points={hexagon} className="ov-hex-outline" />
        <polygon
          points={DIMENSIONS.map((_, i) => {
            const p = pointFor(i, RADIUS * 0.5);
            return `${p.x.toFixed(1)},${p.y.toFixed(1)}`;
          }).join(' ')}
          className="ov-hex-inner"
        />
        {DIMENSIONS.map((d, i) => {
          const p = pointFor(i, RADIUS);
          return <line key={d.key} x1={CENTER} y1={CENTER} x2={p.x} y2={p.y} className="ov-hex-spoke" />;
        })}
        <circle cx={CENTER} cy={CENTER} r="22" className="ov-hex-core" />
        <text x={CENTER} y={CENTER + 4} textAnchor="middle" className="ov-hex-core-text">DQ</text>
        {DIMENSIONS.map((d, i) => {
          const p = pointFor(i, RADIUS);
          return (
            <g
              key={d.key}
              className={`ov-hex-node is-${d.tone} ${i === active ? 'is-active' : ''}`}
              onMouseEnter={() => setActive(i)}
              onClick={() => setActive(i)}
            >
              <circle cx={p.x} cy={p.y} r="11" />
              <text x={p.x} y={p.y + 3.5} textAnchor="middle">{i + 1}</text>
            </g>
          );
        })}
      </svg>

      <ul className="ov-dim-list">
        {DIMENSIONS.map((d, i) => (
          <li key={d.key}>
            <button
              type="button"
              className={`ov-dim-item is-${d.tone} ${i === active ? 'is-active' : ''}`}
              onMouseEnter={() => setActive(i)}
              onFocus={() => setActive(i)}
              onClick={() => setActive(i)}
            >
              <span className="ov-dim-no">{String(i + 1).padStart(2, '0')}</span>
              <span>
                <strong>{d.label}</strong>
                {i === active && <em>{current.text}</em>}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}
