import { useState } from 'react';
import { Link } from 'react-router-dom';
import RobotIcon from '../agent/RobotIcon';

// The three phases of an assessment, as implemented by the Python agent
const PHASES = [
  {
    tag: 'Phase 1',
    title: 'Baseline',
    text: 'Deterministic checks and profiling run first, so the AI starts from facts instead of guesses.',
  },
  {
    tag: 'Phase 2',
    title: 'Agentic investigation',
    text: 'The AI chooses among 20 read-only pandas / scikit-learn tools, runs them on your data and reads the results.',
  },
  {
    tag: 'Phase 3',
    title: 'Structured report + verification',
    text: 'Findings are written as a structured report, then every reported row and value is re-checked on the real table.',
  },
];

// Example questions. The explanations describe the behaviour of the agent in general terms.
const QUESTIONS = [
  {
    q: 'Which columns look suspicious?',
    a: 'The agent combines profiling and outlier tools, then answers with the columns and the evidence it found.',
  },
  {
    q: 'Show me the rows with a missing age.',
    a: 'It filters the dataset with a read-only tool and returns the matching rows, which you can inspect in the table.',
  },
  {
    q: 'How would you clean the date column?',
    a: 'It proposes a transformation and shows a before / after preview. Your original file is never changed.',
  },
];

export default function RaiseAiPanel() {
  const [open, setOpen] = useState(0);
  // Eyes of the robot follow the mouse while it is over the card
  const [eyes, setEyes] = useState({ x: 0, y: 0 });

  const handleMove = (e) => {
    const rect = e.currentTarget.getBoundingClientRect();
    setEyes({
      x: ((e.clientX - rect.left) / rect.width - 0.5) * 8,
      y: ((e.clientY - rect.top) / rect.height - 0.5) * 5,
    });
  };

  return (
    <div className="ov-ai">
      <div
        className="ov-panel ov-ai-card"
        onMouseMove={handleMove}
        onMouseLeave={() => setEyes({ x: 0, y: 0 })}
      >
        <div className="ov-ai-robot">
          <RobotIcon variant="waving" size={140} eyeOffset={eyes} />
        </div>
        <span className="ov-mono">raise_ai · data analyst</span>
        <h3>Hi, I&apos;m RAISE AI. Ask me about your data.</h3>
        <p>
          A conversational analyst that works on the same CSV and maDMP session as the Quality
          Inspector. All LLM calls go through the Python service, so the AI only sees your data
          through its tools.
        </p>
        <Link to="/agent/chat" className="ov-btn ov-btn--primary">
          Ask RAISE AI <span aria-hidden="true">→</span>
        </Link>
      </div>

      <div className="ov-ai-detail">
        <h3 className="ov-side-title">How an assessment runs</h3>
        <ol className="ov-phases">
          {PHASES.map((p) => (
            <li key={p.title}>
              <span className="ov-chip">{p.tag}</span>
              <div>
                <strong>{p.title}</strong>
                <p>{p.text}</p>
              </div>
            </li>
          ))}
        </ol>

        <h3 className="ov-side-title">What you can ask</h3>
        <div className="ov-qa">
          <div className="ov-qa-chips" role="tablist">
            {QUESTIONS.map((item, i) => (
              <button
                key={item.q}
                type="button"
                role="tab"
                aria-selected={open === i}
                className={`ov-qa-chip ${open === i ? 'is-active' : ''}`}
                onClick={() => setOpen(i)}
              >
                {item.q}
              </button>
            ))}
          </div>
          <p className="ov-qa-answer" role="tabpanel">
            {QUESTIONS[open].a}
          </p>
        </div>
      </div>
    </div>
  );
}
