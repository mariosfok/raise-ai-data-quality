import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import { useAgentSession } from '../context/AgentSessionContext';
import useReducedMotion from '../hooks/useReducedMotion';
import useReveal from '../hooks/useReveal';
import TypedHeadline from '../components/landing/TypedHeadline';
import VerificationGate from '../components/landing/VerificationGate';
import PipelineFlow from '../components/landing/PipelineFlow';
import CountUpStat from '../components/landing/CountUpStat';
import RobotIcon from '../components/agent/RobotIcon';
import '../styles/Landing.css';

const AI_PILLARS = [
  {
    code: '01 · analytical_tools',
    title: '20 Deterministic Python Tools',
    text: 'Runs pandas, scikit-learn, maDMP schema rules, PII detection, and outlier checks directly on your CSV.',
    tone: 'plan',
  },
  {
    code: '02 · zero_hallucinations',
    title: 'DataFrame-Verified Findings',
    text: 'Every issue is re-checked against the real table with exact 1-based row indices before being shown to you.',
    tone: 'verified',
  },
  {
    code: '03 · open_ended_chat',
    title: 'Free-Form Analyst Chat',
    text: 'Ask anything in plain language — statistical breakdowns, filtered rows, or non-destructive cleaning previews.',
    tone: 'investigate',
  },
];

export default function Dashboard() {
  const navigate = useNavigate();
  const { datasets } = useDatasets();
  const { session } = useAgentSession();
  const prefersReduced = useReducedMotion();

  // Synchronized live telemetry shared between VerificationGate canvas and TypedHeadline
  const [liveStats, setLiveStats] = useState({ anomalies: 3, quality: 94 });
  const [robotEyes, setRobotEyes] = useState({ x: 0, y: 0 });
  const heroRef = useRef(null);
  const progressBarRef = useRef(null);
  const gateWrapRef = useRef(null);

  // Scroll-reveal hooks for the main editorial bands
  const { ref: aiSectionRef, isVisible: aiSectionVisible } = useReveal(0.12);
  const { ref: pipelineRef, isVisible: pipelineVisible } = useReveal(0.14);
  const { ref: workspaceRef, isVisible: workspaceVisible } = useReveal(0.14);
  const { ref: privacyRef, isVisible: privacyVisible } = useReveal(0.14);
  const { ref: specsRef, isVisible: specsVisible } = useReveal(0.14);

  const handleStatsUpdate = useCallback((stats) => {
    setLiveStats(stats);
  }, []);

  // Scroll-linked progress bar & subtle hero stage parallax (60fps via rAF, no React re-renders)
  useEffect(() => {
    let rafId = null;

    const updateOnScroll = () => {
      rafId = null;
      const scrollTop = window.scrollY || 0;
      const maxScroll = Math.max(
        1,
        document.documentElement.scrollHeight - window.innerHeight
      );
      const progress = Math.min(1, Math.max(0, scrollTop / maxScroll));

      if (progressBarRef.current) {
        progressBarRef.current.style.transform = `scaleX(${progress.toFixed(4)})`;
      }

      if (!prefersReduced && gateWrapRef.current) {
        const shift = Math.min(20, scrollTop * 0.045);
        gateWrapRef.current.style.transform = `translate3d(0, ${(-shift).toFixed(1)}px, 0)`;
      }
    };

    const handleScroll = () => {
      if (!rafId) {
        rafId = window.requestAnimationFrame(updateOnScroll);
      }
    };

    updateOnScroll();
    window.addEventListener('scroll', handleScroll, { passive: true });
    window.addEventListener('resize', handleScroll, { passive: true });
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      window.removeEventListener('scroll', handleScroll);
      window.removeEventListener('resize', handleScroll);
    };
  }, [prefersReduced]);

  // Subtle background dot-grid parallax inside the Deep Ink hero (max +-8px)
  const handleHeroMouseMove = (event) => {
    if (prefersReduced || !heroRef.current) return;
    const rect = heroRef.current.getBoundingClientRect();
    const relX = (event.clientX - rect.left) / rect.width - 0.5;
    const relY = (event.clientY - rect.top) / rect.height - 0.5;
    heroRef.current.style.setProperty('--mx', `${(relX * -16).toFixed(2)}px`);
    heroRef.current.style.setProperty('--my', `${(relY * -16).toFixed(2)}px`);
  };

  const handleHeroMouseLeave = () => {
    if (!heroRef.current) return;
    heroRef.current.style.setProperty('--mx', '0px');
    heroRef.current.style.setProperty('--my', '0px');
  };

  // Cursor-tracking radial spotlight & subtle 3D micro-tilt for interactive cards
  const handleCardMouseMove = (event) => {
    if (prefersReduced) return;
    const card = event.currentTarget;
    const rect = card.getBoundingClientRect();
    const x = event.clientX - rect.left;
    const y = event.clientY - rect.top;
    const relX = x / rect.width - 0.5;
    const relY = y / rect.height - 0.5;

    card.style.setProperty('--spot-x', `${x.toFixed(1)}px`);
    card.style.setProperty('--spot-y', `${y.toFixed(1)}px`);
    card.style.setProperty('--tilt-x', `${(-relY * 3.5).toFixed(2)}deg`);
    card.style.setProperty('--tilt-y', `${(relX * 3.5).toFixed(2)}deg`);
  };

  const handleCardMouseLeave = (event) => {
    const card = event.currentTarget;
    card.style.setProperty('--tilt-x', '0deg');
    card.style.setProperty('--tilt-y', '0deg');
  };

  // Combines spotlight + tilt with smooth eye tracking for the waving RAISE AI robot
  const handleBannerMouseMove = (event) => {
    handleCardMouseMove(event);
    if (prefersReduced) return;
    const rect = event.currentTarget.getBoundingClientRect();
    const relX = (event.clientX - rect.left) / rect.width - 0.5;
    const relY = (event.clientY - rect.top) / rect.height - 0.5;
    setRobotEyes({
      x: relX * 8,
      y: relY * 5,
    });
  };

  const handleBannerMouseLeave = (event) => {
    handleCardMouseLeave(event);
    setRobotEyes({ x: 0, y: 0 });
  };

  // Gentle magnetic hover offset (<= 4px) on primary CTA buttons
  const handleMagneticMove = (event) => {
    if (prefersReduced) return;
    const btn = event.currentTarget;
    const rect = btn.getBoundingClientRect();
    const dx = ((event.clientX - rect.left) / rect.width - 0.5) * 7;
    const dy = ((event.clientY - rect.top) / rect.height - 0.5) * 5;
    btn.style.setProperty('--bx', `${dx.toFixed(2)}px`);
    btn.style.setProperty('--by', `${dy.toFixed(2)}px`);
  };

  const handleMagneticLeave = (event) => {
    event.currentTarget.style.setProperty('--bx', '0px');
    event.currentTarget.style.setProperty('--by', '0px');
  };

  return (
    <div className="landing">
      {/* Subtle scroll-progress rail pinned beneath the sticky navbar */}
      <div className="scroll-progress-track" aria-hidden="true">
        <div ref={progressBarRef} className="scroll-progress-bar" />
      </div>

      {/* 1. DEEP INK HERO — TYPING COMMAND HEADLINE + VERIFICATION GATE */}
      <section
        ref={heroRef}
        className="hero-section"
        onMouseMove={handleHeroMouseMove}
        onMouseLeave={handleHeroMouseLeave}
      >
        <div className="hero-dot-grid" aria-hidden="true" />
        <div className="hero-inner">
          <span className="hero-eyebrow">[ raise_suite · fair_by_design_eosc ]</span>

          <TypedHeadline liveStats={liveStats} />

          <p className="hero-subtitle">
            Upload a CSV dataset — optionally paired with an RDA maDMP. Inspired
            by the RAISE Suite, this assistant runs deterministic quality checks,
            verifies every finding against the real table, and explains each
            deviation so your data becomes FAIR and processing-ready.
          </p>

          <div className="hero-actions">
            <button
              type="button"
              className="btn-raise-primary"
              onClick={() => navigate('/agent')}
              onMouseMove={handleMagneticMove}
              onMouseLeave={handleMagneticLeave}
            >
              <span>
                {session ? `Continue with ${session.filename}` : 'Open Quality Inspector'}
              </span>
              <span className="btn-arrow" aria-hidden="true">→</span>
            </button>
            <button
              type="button"
              className="btn-raise-secondary"
              onClick={() => navigate(session ? '/agent/chat' : '/datasets/upload')}
            >
              <span>{session ? 'Open AI Chat' : 'Generate Draft maDMP'}</span>
              <span className="btn-arrow" aria-hidden="true">›</span>
            </button>
          </div>
        </div>

        {/* Central Interactive Data Verification Canvas */}
        <div ref={gateWrapRef} className="hero-gate-wrap">
          <VerificationGate onStatsUpdate={handleStatsUpdate} />
        </div>
      </section>

      {/* 1B. MEET RAISE AI — SHORT INTRO + 3 CAPABILITY PILLARS + INTERACTIVE GREETING CARD */}
      <section className="landing-band">
        <div
          ref={aiSectionRef}
          className={`landing-container reveal-block ${aiSectionVisible ? 'is-visible' : ''}`}
        >
          <div className="ai-section-intro">
            <span className="feature-kicker feature-kicker--brand">
              [ 01 · meet_raise_ai ]
            </span>
            <h2>Meet RAISE AI — your FAIR research data analyst.</h2>
            <p>
              Aligned with the RAISE Suite&apos;s open-science mission, RAISE AI
              pairs 20 deterministic Python and machine-learning tools with
              agentic LLM reasoning — so you can audit datasets, verify maDMP
              rules, and ask open-ended questions with row-level proof.
            </p>
          </div>

          <div className="ai-pillars-grid">
            {AI_PILLARS.map((pillar, idx) => (
              <div
                key={pillar.code}
                className={`ai-pillar-card interactive-card ai-pillar-card--${pillar.tone}`}
                style={{ '--stagger': `${idx * 90}ms` }}
                onMouseMove={handleCardMouseMove}
                onMouseLeave={handleCardMouseLeave}
              >
                <span className="mono-tag">[ {pillar.code} ]</span>
                <h3>{pillar.title}</h3>
                <p>{pillar.text}</p>
              </div>
            ))}
          </div>

          <div
            className="ai-banner-card interactive-card"
            onMouseMove={handleBannerMouseMove}
            onMouseLeave={handleBannerMouseLeave}
          >
            <div className="ai-banner-copy">
              <span className="ai-banner-kicker">AI Data Analyst</span>
              <h3 className="ai-banner-title">
                Hi, I&apos;m RAISE AI. Ask me about your data.
              </h3>
              <p className="ai-banner-text">
                Analyze datasets, audit quality across six dimensions, and explain every verified finding.
              </p>
              <button
                type="button"
                className="ai-banner-btn"
                onClick={() => navigate('/agent/chat')}
                onMouseMove={handleMagneticMove}
                onMouseLeave={handleMagneticLeave}
              >
                <span>Ask RAISE AI</span>
                <span className="btn-arrow" aria-hidden="true">→</span>
              </button>
            </div>

            <div className="ai-banner-visual">
              <RobotIcon variant="waving" size={150} eyeOffset={robotEyes} />
            </div>
          </div>
        </div>
      </section>

      {/* 2. FEATURE SHOWCASE — EXECUTABLE maDMP PIPELINE (ZIG-ZAG CONNECTED FLOW) */}
      <section className="landing-band landing-band--subtle">
        <div
          ref={pipelineRef}
          className={`landing-container reveal-block ${pipelineVisible ? 'is-visible' : ''}`}
        >
          <div className="feature-row">
            <div className="feature-copy">
              <div className="feature-kicker feature-kicker--plan">
                [ 02 · machine_actionable_dmps ]
              </div>
              <h2 className="feature-heading">
                Turn static Data Management Plans into executable checks.
              </h2>
              <p className="feature-text">
                Instead of filing away a PDF plan at project kickoff, RAISE
                validates your CSV directly against its RDA maDMP payload schema,
                FAIR metadata fields, and personal_data declarations — or drafts
                a maDMP automatically when one does not exist yet.
              </p>
              <ul className="feature-points">
                <li>Detects maDMP contradictions (e.g. personal_data=&quot;no&quot; vs actual PII)</li>
                <li>Validates types, bounds, enums, temporal ranges, and undocumented columns</li>
                <li>Human-in-the-Loop draft maDMP generator for datasets without schemas</li>
              </ul>
            </div>

            <div className="feature-visual">
              <PipelineFlow />
            </div>
          </div>
        </div>
      </section>

      {/* 3. INTERACTIVE WORKSPACE & COLOR-CODED ANALYTICAL TOOLS */}
      <section className="landing-band">
        <div
          ref={workspaceRef}
          className={`landing-container reveal-block ${workspaceVisible ? 'is-visible' : ''}`}
        >
          <div className="feature-row feature-row--reverse">
            <div className="feature-copy">
              <div className="feature-kicker feature-kicker--investigate">
                [ 03 · interactive_workspace ]
              </div>
              <h2 className="feature-heading">
                Inspect findings in the table. Discuss them in a dedicated chat.
              </h2>
              <p className="feature-text">
                Jump directly from any verified finding to its exact highlighted
                rows in the dataset preview, or open the dedicated AI Analyst
                Chat on the same active CSV to request non-destructive cleaning
                previews and statistical breakdowns.
              </p>
              <ul className="feature-points">
                <li>Dedicated full-height AI Chat sharing your active CSV &amp; maDMP session</li>
                <li>One-click &quot;Inspect in table&quot; and &quot;Ask AI about finding&quot; workflow</li>
                <li>Non-destructive before/after cleaning previews that never mutate your file</li>
              </ul>
            </div>

            <div className="feature-visual">
              <div className="tool-bento">
                {/* Tile 1: Plan Sky — Quality & maDMP */}
                <div
                  className="tool-tile interactive-card tool-tile--plan"
                  style={{ '--stagger': '0ms' }}
                  onMouseMove={handleCardMouseMove}
                  onMouseLeave={handleCardMouseLeave}
                >
                  <div className="tool-tile-head">
                    <span className="mono-tag">[ schema_rules ]</span>
                    <svg className="mini-viz" viewBox="0 0 64 24" aria-hidden="true">
                      <rect className="viz-bar" x="4" y="10" width="8" height="12" rx="1.5" />
                      <rect className="viz-bar" x="16" y="4" width="8" height="18" rx="1.5" />
                      <rect className="viz-bar" x="28" y="8" width="8" height="14" rx="1.5" />
                      <rect className="viz-bar" x="40" y="2" width="8" height="20" rx="1.5" />
                      <rect className="viz-bar viz-bar--accent" x="52" y="6" width="8" height="16" rx="1.5" />
                    </svg>
                  </div>
                  <strong>Quality &amp; maDMP</strong>
                  <span>Missing tokens, types, ranges, enums, FAIR fields</span>
                </div>

                {/* Tile 2: Anomaly Coral — Anomaly Detection */}
                <div
                  className="tool-tile interactive-card tool-tile--anomaly"
                  style={{ '--stagger': '80ms' }}
                  onMouseMove={handleCardMouseMove}
                  onMouseLeave={handleCardMouseLeave}
                >
                  <div className="tool-tile-head">
                    <span className="mono-tag">[ ml_outliers ]</span>
                    <svg className="mini-viz" viewBox="0 0 64 24" aria-hidden="true">
                      <polyline
                        className="viz-line"
                        fill="none"
                        points="2,18 14,15 24,17 34,13 44,4 54,15 62,14"
                      />
                      <circle className="viz-dot-alert" cx="44" cy="4" r="3" />
                    </svg>
                  </div>
                  <strong>Anomaly Detection</strong>
                  <span>IQR, Z-score, MAD, Isolation Forest &amp; typo clustering</span>
                </div>

                {/* Tile 3: Signal Amber — GDPR & Privacy */}
                <div
                  className="tool-tile interactive-card tool-tile--investigate"
                  style={{ '--stagger': '160ms' }}
                  onMouseMove={handleCardMouseMove}
                  onMouseLeave={handleCardMouseLeave}
                >
                  <div className="tool-tile-head">
                    <span className="mono-tag">[ gdpr_scan ]</span>
                    <svg className="mini-viz" viewBox="0 0 64 24" aria-hidden="true">
                      <rect className="viz-cell" x="4" y="6" width="12" height="12" rx="2" />
                      <rect className="viz-cell viz-cell--alert" x="20" y="6" width="12" height="12" rx="2" />
                      <rect className="viz-cell" x="36" y="6" width="12" height="12" rx="2" />
                      <rect className="viz-cell" x="52" y="6" width="8" height="12" rx="2" />
                    </svg>
                  </div>
                  <strong>GDPR &amp; Privacy</strong>
                  <span>Emails, IBANs, IPs, personal_data conflict detection</span>
                </div>

                {/* Tile 4: Proof Mint — Temporal & Relations */}
                <div
                  className="tool-tile interactive-card tool-tile--verified"
                  style={{ '--stagger': '240ms' }}
                  onMouseMove={handleCardMouseMove}
                  onMouseLeave={handleCardMouseLeave}
                >
                  <div className="tool-tile-head">
                    <span className="mono-tag">[ cross_col ]</span>
                    <svg className="mini-viz" viewBox="0 0 64 24" aria-hidden="true">
                      <line className="viz-track" x1="4" y1="8" x2="60" y2="8" />
                      <line className="viz-track" x1="4" y1="16" x2="60" y2="16" />
                      <circle className="viz-node" cx="16" cy="8" r="3" />
                      <circle className="viz-node" cx="46" cy="8" r="3" />
                      <circle className="viz-node" cx="28" cy="16" r="3" />
                      <line className="viz-link" x1="16" y1="8" x2="28" y2="16" />
                    </svg>
                  </div>
                  <strong>Temporal &amp; Relations</strong>
                  <span>Mixed dates, inverted ranges, cross-column checks</span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 4. WHY DATA QUALITY MATTERS — RAISE FAIR-BY-DESIGN MISSION */}
      <section className="landing-band landing-band--subtle">
        <div
          ref={privacyRef}
          className={`landing-container reveal-block ${privacyVisible ? 'is-visible' : ''}`}
        >
          <div className="feature-row">
            <div className="feature-copy">
              <div className="feature-kicker feature-kicker--verified">
                [ 04 · raise_suite_vision ]
              </div>
              <h2 className="feature-heading">
                From downloadable files to processing-ready science.
              </h2>
              <p className="feature-text">
                In the RAISE Suite &amp; EOSC paradigm, algorithms move to the
                data rather than researchers downloading raw files. For that
                compute-to-data workflow to succeed, datasets must be
                FAIR-by-Design and verified before analysis — turning static
                tables into trustworthy, processing-ready research assets.
              </p>
              <ul className="feature-points">
                <li>
                  Compute-to-data readiness — catch silent outliers, missing
                  tokens, and mixed formats before remote algorithms run
                </li>
                <li>
                  Executable maDMP lifecycle — ensure datasets truly match
                  their RDA metadata, schemas, and DMP-ID specifications
                </li>
                <li>
                  GDPR-aware &amp; flexible deployment — surface PII conflicts
                  early, and self-host locally with Docker + LM Studio for
                  sensitive research nodes
                </li>
              </ul>
            </div>

            <div className="feature-visual">
              <div
                className="arch-frame interactive-card"
                onMouseMove={handleCardMouseMove}
                onMouseLeave={handleCardMouseLeave}
              >
                <div className="arch-frame-head">
                  <span className="mono-tag">[ raise_suite · eosc_aligned ]</span>
                  <span className="arch-lock">Processing-Ready</span>
                </div>

                <blockquote className="mission-quote">
                  &ldquo;Enabling the transition from merely downloadable open
                  data to data that is directly accessible for processing.&rdquo;
                </blockquote>

                <div className="arch-stack">
                  <div className="arch-layer arch-layer--plan">
                    <div>
                      <strong>Documented &amp; Discoverable</strong>
                      <span>Clear metadata and executable maDMP rules replace undocumented files</span>
                    </div>
                    <span className="mission-step-tag">FAIR</span>
                  </div>

                  <div className="arch-bus" aria-hidden="true">
                    <span className="arch-bus-line" />
                    <span className="arch-bus-pulse" />
                  </div>

                  <div className="arch-layer arch-layer--investigate">
                    <div>
                      <strong>Validated Before Processing</strong>
                      <span>Completeness, validity, and consistency verified before algorithms run</span>
                    </div>
                    <span className="mission-step-tag">Quality</span>
                  </div>

                  <div className="arch-bus" aria-hidden="true">
                    <span className="arch-bus-line" />
                    <span className="arch-bus-pulse arch-bus-pulse--delay" />
                  </div>

                  <div className="arch-layer arch-layer--verified">
                    <div>
                      <strong>Trustworthy &amp; Reusable</strong>
                      <span>Privacy-checked datasets ready for reproducible, compute-to-data research</span>
                    </div>
                    <span className="mission-step-tag">Ready</span>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 5. KEY SPECS, COMPARISON TABLE & RECENT WORKSPACE ACTIVITY */}
      <section className="landing-band">
        <div
          ref={specsRef}
          className={`landing-container reveal-block ${specsVisible ? 'is-visible' : ''}`}
        >
          <div className="section-intro">
            <span className="feature-kicker feature-kicker--brand">
              [ 05 · platform_benchmarks ]
            </span>
            <h2>Built for FAIR research workflows.</h2>
            <p>
              Combining deterministic validation with verified AI explanations
              across six data quality dimensions.
            </p>
          </div>

          <div className="specs-grid">
            <CountUpStat
              target={20}
              label="Analytical Tools"
              detail="Read-only pandas & ML"
              tone="plan"
            />
            <CountUpStat
              target={6}
              label="Quality Dimensions"
              detail="Completeness to Privacy"
              tone="investigate"
            />
            <CountUpStat
              staticText="RDA"
              label="maDMP Standard"
              detail="Schema & FAIR checks"
              tone="anomaly"
            />
            <CountUpStat
              target={100}
              suffix="%"
              label="Row-Verified"
              detail="Checked on live DataFrame"
              tone="verified"
            />
          </div>

          <div className="compare-table-wrap">
            <table className="compare-table">
              <thead>
                <tr>
                  <th>Capability</th>
                  <th>Static DMP + Manual Scripts</th>
                  <th className="compare-col-raise">RAISE AI Data Quality</th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td>maDMP Enforcement</td>
                  <td>Passive PDF written once at kickoff</td>
                  <td className="compare-cell-raise">
                    <span className="status-dot status-dot--plan" aria-hidden="true" />
                    Executable schema, FAIR &amp; personal_data checks
                  </td>
                </tr>
                <tr>
                  <td>Semantic &amp; Plausibility Checks</td>
                  <td>Requires hand-written domain rules</td>
                  <td className="compare-cell-raise">
                    <span className="status-dot status-dot--anomaly" aria-hidden="true" />
                    Verified outliers, typos &amp; cross-column explanations
                  </td>
                </tr>
                <tr>
                  <td>Interactive Exploration</td>
                  <td>Static error logs</td>
                  <td className="compare-cell-raise">
                    <span className="status-dot status-dot--investigate" aria-hidden="true" />
                    Dedicated AI Chat chaining 20 read-only analytical tools
                  </td>
                </tr>
                <tr>
                  <td>Privacy &amp; Governance</td>
                  <td>Manual PII checks &amp; undocumented exports</td>
                  <td className="compare-cell-raise">
                    <span className="status-dot status-dot--verified" aria-hidden="true" />
                    Automated PII/maDMP conflict checks + Cloud or self-hosted Local LLM
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          {datasets.length > 0 && (
            <div className="recent-strip">
              <div className="recent-strip-header">
                <div>
                  <span className="mono-tag">[ workspace_log ]</span>
                  <h3>Recent Workspace Activity</h3>
                </div>
                <button
                  type="button"
                  className="text-button"
                  onClick={() => navigate('/agent')}
                >
                  Open Quality Inspector &rsaquo;
                </button>
              </div>
              <div className="recent-list">
                {datasets.slice(0, 4).map((d) => {
                  const hasIssues = typeof d.totalIssues === 'number' && d.totalIssues > 0;
                  return (
                    <div key={d.id} className="recent-row">
                      <strong>{d.filename}</strong>
                      <span className="recent-type">
                        {d.analysisType === 'madmp'
                          ? 'Data Quality Analysis'
                          : 'maDMP Generation'}
                      </span>
                      <span
                        className={`recent-badge ${
                          hasIssues ? 'recent-badge--anomaly' : 'recent-badge--verified'
                        }`}
                      >
                        {d.totalIssues ?? '—'} issues
                      </span>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>
      </section>

      {/* 6. DEEP INK FINAL CTA */}
      <section className="cta-section">
        <div className="cta-inner">
          <span className="hero-eyebrow">[ ready_to_verify ]</span>
          <h2>Put your maDMP into practice.</h2>
          <p>
            Upload a dataset, verify it against FAIR &amp; maDMP rules, and explore
            every finding in the dedicated AI Analyst Chat.
          </p>
          <div className="hero-actions">
            <button
              type="button"
              className="btn-raise-primary"
              onClick={() => navigate('/agent')}
              onMouseMove={handleMagneticMove}
              onMouseLeave={handleMagneticLeave}
            >
              <span>Open Quality Inspector</span>
              <span className="btn-arrow" aria-hidden="true">→</span>
            </button>
            <button
              type="button"
              className="btn-raise-secondary"
              onClick={() => navigate('/datasets/upload')}
            >
              <span>Generate Draft maDMP</span>
              <span className="btn-arrow" aria-hidden="true">›</span>
            </button>
          </div>
        </div>
      </section>

      {/* 7. COMPACT FOOTER */}
      <footer className="landing-footer">
        <div className="landing-footer-inner">
          <span className="footer-brand">
            <span className="mono-tag">[ raise_suite ]</span>
            <span>AI Data Quality Assistant · FAIR-by-Design Open Science</span>
          </span>
          <div className="footer-links">
            <Link to="/">Overview</Link>
            <Link to="/agent">Quality Inspector</Link>
            <Link to="/agent/chat">AI Chat</Link>
            <Link to="/datasets/upload">maDMP Schema</Link>
          </div>
        </div>
      </footer>
    </div>
  );
}
