import { useEffect, useState } from 'react';
import useReducedMotion from '../../hooks/useReducedMotion';

// Tokenized command line so each part gets subtle syntax highlighting while typing
const COMMAND_TOKENS = [
  { text: '$ ', cls: 'tok-prompt' },
  { text: 'raise verify ', cls: 'tok-cmd' },
  { text: '--plan ', cls: 'tok-flag' },
  { text: 'maDMP.json ', cls: 'tok-plan' },
  { text: '--data ', cls: 'tok-flag' },
  { text: 'clinical_trial.csv', cls: 'tok-verified' },
];

// Tokenized main headline so "Plan" glows Plan Sky and "Practice" glows Proof Mint
const HEADLINE_TOKENS = [
  { text: 'From ', cls: 'tok-plain' },
  { text: 'Plan', cls: 'tok-plan' },
  { text: ' to ', cls: 'tok-plain' },
  { text: 'Practice', cls: 'tok-verified' },
  { text: '.', cls: 'tok-punct' },
];

const COMMAND_FULL = COMMAND_TOKENS.map((t) => t.text).join('');
const HEADLINE_FULL = HEADLINE_TOKENS.map((t) => t.text).join('');

// Slices a list of syntax-highlighted tokens up to `charCount` visible characters
function renderTypedTokens(tokens, charCount) {
  let remaining = charCount;
  return tokens.map((token, index) => {
    if (remaining <= 0) return null;
    const slice = token.text.slice(0, remaining);
    remaining -= slice.length;
    return (
      <span key={index} className={token.cls}>
        {slice}
      </span>
    );
  });
}

// Returns a natural typing delay in milliseconds (slight pauses on spaces & punctuation)
function getCharDelay(char, isCommand) {
  if (char === ' ') return isCommand ? 26 : 55;
  if (char === '-' || char === '.' || char === '_') return isCommand ? 38 : 70;
  return isCommand ? 22 : 44;
}

export default function TypedHeadline({ liveStats }) {
  const prefersReduced = useReducedMotion();

  // Stage 1: type command -> Stage 2: type headline -> Stage 3: idle & synced status
  const [cmdChars, setCmdChars] = useState(0);
  const [titleChars, setTitleChars] = useState(0);
  const [phase, setPhase] = useState('typing-cmd');

  useEffect(() => {
    if (prefersReduced) return undefined;

    let timerId;

    if (phase === 'typing-cmd') {
      if (cmdChars < COMMAND_FULL.length) {
        const nextChar = COMMAND_FULL[cmdChars];
        timerId = window.setTimeout(() => {
          setCmdChars((c) => c + 1);
        }, getCharDelay(nextChar, true));
      } else {
        // Brief pause after command finishes before executing into the main H1
        timerId = window.setTimeout(() => {
          setPhase('typing-title');
        }, 260);
      }
    } else if (phase === 'typing-title') {
      if (titleChars < HEADLINE_FULL.length) {
        const nextChar = HEADLINE_FULL[titleChars];
        timerId = window.setTimeout(() => {
          setTitleChars((c) => c + 1);
        }, getCharDelay(nextChar, false));
      } else {
        timerId = window.setTimeout(() => {
          setPhase('done');
        }, 0);
      }
    }

    return () => window.clearTimeout(timerId);
  }, [prefersReduced, phase, cmdChars, titleChars]);

  // Derive final state immediately when the user prefers reduced motion
  const visibleCmdChars = prefersReduced ? COMMAND_FULL.length : cmdChars;
  const visibleTitleChars = prefersReduced ? HEADLINE_FULL.length : titleChars;
  const currentPhase = prefersReduced ? 'done' : phase;

  const isTypingCmd = currentPhase === 'typing-cmd';
  const isTypingTitle = currentPhase === 'typing-title';
  const isDone = currentPhase === 'done';

  return (
    <div className="typed-headline-wrap">
      {/* 1. Live terminal command line */}
      <div className="hero-cmd-bar" aria-hidden="true">
        <span className="hero-cmd-dot" />
        <code className="hero-cmd-code">
          {renderTypedTokens(COMMAND_TOKENS, visibleCmdChars)}
          {isTypingCmd && <span className="term-cursor term-cursor--solid" />}
        </code>
      </div>

      {/* 2. Accessible H1: full text for screen readers/SEO, animated syntax-highlighted layer visually */}
      <h1 className="hero-title">
        <span className="sr-only">{HEADLINE_FULL}</span>
        <span aria-hidden="true" className="hero-title-typed">
          {renderTypedTokens(HEADLINE_TOKENS, visibleTitleChars)}
          {(isTypingTitle || isDone) && (
            <span
              className={`term-cursor term-cursor--lg ${
                isTypingTitle ? 'term-cursor--solid' : 'term-cursor--blink'
              }`}
            />
          )}
        </span>
      </h1>

      {/* 3. Live verification telemetry bar synchronized with the Verification Gate canvas */}
      <div className={`hero-telemetry ${isDone ? 'is-ready' : ''}`}>
        <span className="telemetry-item telemetry-item--verified">
          <span className="telemetry-check" aria-hidden="true">✓</span>
          <span>20 local tools</span>
        </span>
        <span className="telemetry-sep" aria-hidden="true">·</span>
        <span className="telemetry-item telemetry-item--anomaly">
          <span>{liveStats?.anomalies ?? 3} anomalies flagged</span>
        </span>
        <span className="telemetry-sep" aria-hidden="true">·</span>
        <span className="telemetry-item telemetry-item--plan">
          <span>quality {liveStats?.quality ?? 94}%</span>
        </span>
      </div>
    </div>
  );
}
