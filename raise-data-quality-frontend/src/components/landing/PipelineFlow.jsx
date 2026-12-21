import useReveal from '../../hooks/useReveal';

const PHASES = [
  {
    id: 'phase_01',
    tag: 'phase_01 · deterministic',
    title: 'Baseline & maDMP Validation',
    badge: 'Plan Sky',
    tone: 'plan',
    align: 'left',
    description:
      'Cross-checks your CSV against RDA maDMP payload schemas, completeness, duplicates, FAIR metadata, temporal ranges, and personal_data declarations.',
  },
  {
    id: 'phase_02',
    tag: 'phase_02 · tool_loop',
    title: 'Agentic Investigation',
    badge: 'Signal Amber',
    tone: 'investigate',
    align: 'right',
    description:
      'An AI agent orchestrates 20 read-only pandas & scikit-learn tools to investigate outliers, typo clusters, and subtle cross-column contradictions.',
  },
  {
    id: 'phase_03',
    tag: 'phase_03 · anti_hallucination',
    title: 'DataFrame Verification',
    badge: 'Proof Mint',
    tone: 'verified',
    align: 'left',
    description:
      'Every candidate finding is re-verified directly against the real DataFrame, deduplicated by row overlap, and stamped with its exact evidence origin.',
  },
];

// Confluence-inspired zig-zag pipeline with orthogonal SVG connectors that draw on scroll
export default function PipelineFlow() {
  const { ref, isVisible } = useReveal(0.15);

  return (
    <div ref={ref} className={`pipeline-flow ${isVisible ? 'is-visible' : ''}`}>
      {PHASES.map((phase, idx) => (
        <div key={phase.id} className="pipeline-step-group">
          <article
            className={`pipeline-card pipeline-card--${phase.tone} pipeline-card--${phase.align}`}
            style={{ '--delay': `${idx * 140}ms` }}
          >
            <div className="pipeline-card-top">
              <span className="mono-tag">[{phase.tag}]</span>
              <span className={`phase-pill phase-pill--${phase.tone}`}>{phase.badge}</span>
            </div>
            <h3>{phase.title}</h3>
            <p>{phase.description}</p>
          </article>

          {/* Orthogonal connector arrow between cards */}
          {idx < PHASES.length - 1 && (
            <div className="pipeline-connector" aria-hidden="true">
              {idx === 0 ? (
                <svg viewBox="0 0 420 56" fill="none" preserveAspectRatio="none">
                  <path
                    className="connector-path connector-path--plan"
                    d="M 110 2 L 110 28 Q 110 38 120 38 L 300 38 Q 310 38 310 48 L 310 54"
                  />
                  <circle className="connector-dot connector-dot--plan" cx="210" cy="38" r="3.5" />
                </svg>
              ) : (
                <svg viewBox="0 0 420 56" fill="none" preserveAspectRatio="none">
                  <path
                    className="connector-path connector-path--investigate"
                    d="M 310 2 L 310 28 Q 310 38 300 38 L 120 38 Q 110 38 110 48 L 110 54"
                  />
                  <circle
                    className="connector-dot connector-dot--investigate"
                    cx="210"
                    cy="38"
                    r="3.5"
                  />
                </svg>
              )}
            </div>
          )}
        </div>
      ))}
    </div>
  );
}
