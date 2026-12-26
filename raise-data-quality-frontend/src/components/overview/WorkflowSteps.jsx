// The five stages of the processing pipeline.
// `engine` tells the user who does the work: deterministic code, AI, or both.
const STEPS = [
  {
    title: 'Upload Dataset',
    text: 'Upload a CSV and optionally provide metadata or a maDMP document.',
    engine: 'Input',
    tone: 'plan',
  },
  {
    title: 'Automated Profiling',
    text: 'Structure, statistics and baseline quality indicators are computed.',
    engine: 'Deterministic',
    tone: 'plan',
  },
  {
    title: 'AI Investigation',
    text: 'The AI agent calls specialised Python tools to collect extra evidence.',
    engine: 'AI + tools',
    tone: 'investigate',
  },
  {
    title: 'Verification',
    text: 'Every reported row and value is checked against the real dataset.',
    engine: 'Deterministic',
    tone: 'verified',
  },
  {
    title: 'Quality Report',
    text: 'Structured findings, recommendations and further exploration.',
    engine: 'Output',
    tone: 'verified',
  },
];

export default function WorkflowSteps() {
  return (
    <ol className="ov-flow">
      {STEPS.map((step, i) => (
        <li key={step.title} className={`ov-flow-step is-${step.tone}`} style={{ '--i': i }}>
          <div className="ov-flow-node">
            <span>{i + 1}</span>
          </div>
          <div className="ov-flow-card">
            <span className="ov-chip">{step.engine}</span>
            <h3>{step.title}</h3>
            <p>{step.text}</p>
          </div>
        </li>
      ))}
    </ol>
  );
}
