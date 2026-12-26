import { useCallback, useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import { useAgentSession } from '../context/AgentSessionContext';
import VerificationGate from '../components/landing/VerificationGate';
import OverviewSection from '../components/overview/OverviewSection';
import DatasetMock from '../components/overview/DatasetMock';
import QualityDimensions from '../components/overview/QualityDimensions';
import EcosystemDiagram from '../components/overview/EcosystemDiagram';
import WorkflowSteps from '../components/overview/WorkflowSteps';
import InteractiveBackground from '../components/overview/InteractiveBackground';
import RaiseAiPanel from '../components/overview/RaiseAiPanel';
import MadmpGenerator from '../components/overview/MadmpGenerator';
// Landing.css still holds the styles of the VerificationGate canvas used in the hero
import '../styles/Landing.css';
import '../styles/Overview.css';

// Section A: common problems found in real-world datasets
const PROBLEMS = [
  'Missing values and incomplete records',
  'Duplicate observations',
  'Invalid values and inconsistent formats',
  'Outliers and suspicious patterns',
  'Contradictions between columns',
  'Exposed personal information (PII)',
  'Missing or insufficient metadata',
];

// Section B: what data quality connects to
const IMPACTS = [
  { title: 'Reliable science', text: 'Trustworthy conclusions need trustworthy inputs.' },
  { title: 'Reproducibility', text: 'Others can only repeat an analysis on data they can understand.' },
  { title: 'Statistics and ML', text: 'Models silently learn from errors, gaps and bias in the data.' },
  { title: 'Interoperability and reuse', text: 'Consistent structure lets datasets be combined and reused.' },
  { title: 'FAIR principles', text: 'Findable, Accessible, Interoperable and Reusable data needs quality and metadata.' },
  { title: 'Governance', text: 'Responsible management covers privacy, documentation and accountability.' },
];

// Links of the sticky in-page navigation (ids match the sections below)
const NAV = [
  { id: 'understanding-data', label: 'Research data' },
  { id: 'why-quality', label: 'Why quality' },
  { id: 'raise-suite', label: 'RAISE Suite' },
  { id: 'solution', label: 'Our solution' },
  { id: 'madmp', label: 'Create a maDMP' },
  { id: 'raise-ai', label: 'RAISE AI' },
  { id: 'how-it-works', label: 'How it works' },
  { id: 'outcome', label: 'Outcome' },
];

const FAIR = ['Findable', 'Accessible', 'Interoperable', 'Reusable'];

// Section D: the six capabilities of the application
const CAPABILITIES = [
  {
    title: 'Automated Quality Assessment',
    text: 'Six dimensions: completeness, validity, uniqueness, consistency, plausibility and privacy / PII.',
    tone: 'plan',
  },
  {
    title: 'Profiling and Anomaly Detection',
    text: 'Dataset and column profiling, IQR, Z-score and MAD outliers, multivariate anomalies, suspicious patterns.',
    tone: 'investigate',
  },
  {
    title: 'AI Data Analyst',
    text: 'Ask questions in natural language. The agent investigates issues with tools and gathers evidence.',
    tone: 'verified',
  },
  {
    title: 'Evidence-Based Verification',
    text: 'Findings are checked against the actual DataFrame, including row indices and cell values, to limit hallucinations.',
    tone: 'verified',
  },
  {
    title: 'FAIR and maDMP Governance',
    text: 'JSON Schema and Frictionless Table Schema validation, RDA / RAISE maDMP support and schema suggestions.',
    tone: 'plan',
  },
  {
    title: 'Non-Destructive Cleaning',
    text: 'Suggested actions with a preview before applying. The original dataset is preserved.',
    tone: 'anomaly',
  },
];

const OUTCOMES = [
  'Understand the condition of your datasets',
  'Identify hidden data quality problems',
  'Investigate issues with AI-assisted analysis',
  'Validate dataset structure and metadata',
  'Make informed decisions before downstream processing',
  'Improve readiness for FAIR-oriented workflows',
];

export default function Dashboard() {
  const { datasets } = useDatasets();
  const { session } = useAgentSession();
  const progressBarRef = useRef(null);

  // The hero canvas reports live stats; the new hero does not display them, so we ignore them.
  const handleStatsUpdate = useCallback(() => {}, []);

  // Scroll-linked progress bar (updates a CSS transform directly, no React re-render)
  useEffect(() => {
    const update = () => {
      const max = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
      const progress = Math.min(1, Math.max(0, (window.scrollY || 0) / max));
      if (progressBarRef.current) {
        progressBarRef.current.style.transform = `scaleX(${progress.toFixed(4)})`;
      }
    };
    update();
    window.addEventListener('scroll', update, { passive: true });
    window.addEventListener('resize', update, { passive: true });
    return () => {
      window.removeEventListener('scroll', update);
      window.removeEventListener('resize', update);
    };
  }, []);

  return (
    <div className="landing ov">
      <div className="scroll-progress-track" aria-hidden="true">
        <div ref={progressBarRef} className="scroll-progress-bar" />
      </div>
      <InteractiveBackground />

      {/* ---------- HERO ---------- */}
      <header className="ov-hero">
        <div className="ov-hero-copy">
          <span className="ov-kicker">[ raise_suite · data_quality ]</span>
          <h1>
            Research data you can <span className="ov-grad">actually trust.</span>
          </h1>
          <p className="ov-hero-sub">
            Inspired by the Horizon Europe <strong>RAISE Suite</strong> (Research Analysis
            Identifier System) ecosystem, RAISE AI Data Quality inspects, validates and explains
            the quality of research datasets. It combines deterministic analysis with AI-assisted
            investigation, and checks every finding against the real data.
          </p>
          <div className="ov-actions">
            <Link to="/agent" className="ov-btn ov-btn--primary">
              {session ? `Continue with ${session.filename}` : 'Open Quality Inspector'}
              <span aria-hidden="true">→</span>
            </Link>
            <a href="#understanding-data" className="ov-btn ov-btn--ghost">
              Read the story
              <span aria-hidden="true">↓</span>
            </a>
          </div>
        </div>
        <div className="ov-hero-visual">
          <VerificationGate onStatsUpdate={handleStatsUpdate} />
        </div>
      </header>

      {/* In-page navigation: each link scrolls to a section id below */}
      <nav className="ov-subnav" aria-label="Overview sections">
        {NAV.map((n) => (
          <a key={n.id} href={`#${n.id}`}>
            {n.label}
          </a>
        ))}
      </nav>

      {/* ---------- A. UNDERSTANDING RESEARCH DATA ---------- */}
      <OverviewSection
        id="understanding-data"
        index="01"
        kicker="[ understanding_research_data ]"
        title="A dataset can look perfect and still be wrong."
        lead="Research datasets are the foundation of scientific analysis, experiments, statistical models and AI/ML applications. Real-world data, however, rarely arrives clean."
      >
        <div className="ov-split">
          <DatasetMock />
          <div className="ov-side">
            <h3 className="ov-side-title">Common problems in real datasets</h3>
            <ul className="ov-checklist is-warn">
              {PROBLEMS.map((p) => (
                <li key={p}>{p}</li>
              ))}
            </ul>
          </div>
        </div>
      </OverviewSection>

      {/* ---------- B. WHY DATA QUALITY MATTERS ---------- */}
      <OverviewSection
        id="why-quality"
        tone="subtle"
        index="02"
        kicker="[ why_data_quality_matters ]"
        title="Quality is more than a clean CSV file."
        lead="Data quality decides whether results can be believed, repeated and reused."
      >
        <div className="ov-chain" aria-label="Research data leads to data quality, which leads to FAIR principles">
          <div className="ov-chain-node">Research Data</div>
          <span className="ov-chain-link" aria-hidden="true" />
          <div className="ov-chain-node is-accent">Data Quality</div>
          <span className="ov-chain-link" aria-hidden="true" />
          <div className="ov-chain-node ov-chain-fair">
            <span>FAIR Principles</span>
            <small>{FAIR.join(' · ')}</small>
          </div>
        </div>

        <div className="ov-impact-grid">
          {IMPACTS.map((item, i) => (
            <div key={item.title} className="ov-impact">
              <span className="ov-impact-no">{String(i + 1).padStart(2, '0')}</span>
              <strong>{item.title}</strong>
              <p>{item.text}</p>
            </div>
          ))}
        </div>

        <blockquote className="ov-quote">
          Poor-quality data can lead to misleading analysis, unreliable AI predictions, and
          research results that cannot be confidently reproduced.
          <footer>
            Finding problems early, before downstream processing, is far more useful than
            discovering them after the analysis has already been done.
          </footer>
        </blockquote>
      </OverviewSection>

      {/* ---------- C. UNDERSTANDING RAISE SUITE ---------- */}
      <OverviewSection
        id="raise-suite"
        index="03"
        kicker="[ understanding_raise_suite ]"
        title="What is RAISE Suite? From shared files to processing-ready data."
        lead="RAISE (Research Analysis Identifier System) and its Horizon Europe follow-on project, RAISE Suite, form an open-science ecosystem integrated with the European Open Science Cloud (EOSC)."
      >
        <div className="ov-split ov-split--eco">
          <EcosystemDiagram />
          <div className="ov-side">
            <p className="ov-text">
              RAISE shifts open science from simply downloading raw files to making{' '}
              <strong>data open for processing</strong> — bringing algorithms to the data inside a{' '}
              <strong>FAIR-by-Design</strong>, privacy-preserving infrastructure.
            </p>
            <p className="ov-text">
              It supports provenance and governance through persistent{' '}
              <strong>Research Analysis Identifiers</strong> and{' '}
              <strong>Machine-Actionable Data Management Plans (maDMPs)</strong> that software can
              read and act on.
            </p>
            <p className="ov-text">
              For data to be genuinely processing-ready, its <strong>quality</strong>,{' '}
              <strong>structure</strong>, <strong>metadata</strong> and <strong>governance</strong>{' '}
              must be verified before analysis.
            </p>
            <p className="ov-note">
              RAISE AI Data Quality does not implement the whole RAISE Suite. It is a
              complementary Data Quality assessment and governance tool that supports this vision.
            </p>
          </div>
        </div>
      </OverviewSection>

      {/* ---------- D. OUR SOLUTION ---------- */}
      <OverviewSection
        id="solution"
        tone="subtle"
        index="04"
        kicker="[ raise_ai_data_quality ]"
        title="Inspect, validate and investigate, in one place."
        lead="Before researchers can trust a dataset it has to be inspected, profiled and checked. Doing that by hand is slow, hard to scale, and easily misses hidden inconsistencies. This application offers an integrated environment that combines deterministic analysis with AI-assisted investigation."
      >
        <div className="ov-split ov-split--dims">
          <div>
            <h3 className="ov-side-title">Six quality dimensions</h3>
            <QualityDimensions />
          </div>
          <div className="ov-cap-list">
            {CAPABILITIES.map((c) => (
              <div key={c.title} className={`ov-cap is-${c.tone}`}>
                <span className="ov-cap-bar" aria-hidden="true" />
                <div>
                  <strong>{c.title}</strong>
                  <p>{c.text}</p>
                </div>
              </div>
            ))}
          </div>
        </div>
      </OverviewSection>

      {/* ---------- maDMP generation ---------- */}
      <OverviewSection
        id="madmp"
        tone="subtle"
        index="05"
        kicker="[ create_your_madmp ]"
        title="No maDMP? Create one from your dataset."
        lead="A machine-actionable DMP turns documentation into rules that software can check. If you do not have one, the application drafts it for you from your CSV, and you stay in control of the final result."
      >
        <MadmpGenerator />
      </OverviewSection>

      {/* ---------- RAISE AI: what it is and how it works ---------- */}
      <OverviewSection
        id="raise-ai"
        index="06"
        kicker="[ meet_raise_ai ]"
        title="Meet RAISE AI, your research data analyst."
        lead="RAISE AI is the AI agent inside the application. It does not guess: it investigates your dataset with analytical tools and its findings are verified before you see them."
      >
        <RaiseAiPanel />
      </OverviewSection>

      {/* ---------- E. HOW IT WORKS ---------- */}
      <OverviewSection
        id="how-it-works"
        index="07"
        kicker="[ how_it_works ]"
        title="Deterministic methods and AI, working together."
        lead="The LLM is never the sole source of truth. Code computes the evidence and code verifies the result; the AI investigates in between."
      >
        <WorkflowSteps />
      </OverviewSection>

      {/* ---------- F. FINAL OUTCOME ---------- */}
      <OverviewSection
        id="outcome"
        tone="subtle"
        index="08"
        kicker="[ the_outcome ]"
        title="Raw research datasets become better-understood, validated and more trustworthy assets."
      >
        <div className="ov-split ov-split--outcome">
          <ul className="ov-checklist is-ok">
            {OUTCOMES.map((o) => (
              <li key={o}>{o}</li>
            ))}
          </ul>

          <div className="ov-cta">
            <span className="ov-mono">ready_to_verify</span>
            <h3>Start with your own dataset.</h3>
            <p>Upload a CSV and get a verified quality report you can explore with the AI analyst.</p>
            <div className="ov-actions">
              <Link to="/agent" className="ov-btn ov-btn--primary">
                Open Quality Inspector <span aria-hidden="true">→</span>
              </Link>
              <Link to={session ? '/agent/chat' : '/datasets/upload'} className="ov-btn ov-btn--ghost">
                {session ? 'Open AI Chat' : 'Generate Draft maDMP'}
              </Link>
            </div>
          </div>
        </div>

        {datasets.length > 0 && (
          <div className="ov-recent">
            <span className="ov-mono">workspace_log · recent activity</span>
            {datasets.slice(0, 4).map((d) => {
              const hasIssues = typeof d.totalIssues === 'number' && d.totalIssues > 0;
              return (
                <div key={d.id} className="ov-recent-row">
                  <strong>{d.filename}</strong>
                  <span>{d.analysisType === 'madmp' ? 'Data Quality Analysis' : 'maDMP Generation'}</span>
                  <span className={`ov-badge ${hasIssues ? 'is-warn' : 'is-ok'}`}>
                    {d.totalIssues ?? '—'} issues
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </OverviewSection>

      <footer className="ov-footer">
        <span className="ov-mono">Thesis for the University Of Macedonia</span>
        <nav>
          <Link to="/">Overview</Link>
          <Link to="/agent">Quality Inspector</Link>
          <Link to="/datasets/upload">maDMP Schema</Link>
        </nav>
      </footer>
    </div>
  );
}
