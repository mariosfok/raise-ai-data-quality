import { useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAgentSession } from '../context/AgentSessionContext';
import {
  exportAssessmentJson,
  exportAssessmentMarkdown,
} from '../utils/reportExport';
import DatasetPreviewTable from '../components/agent/DatasetPreviewTable';
import '../styles/AiAgent.css';

export default function AiAgent() {
  const navigate = useNavigate();
  const {
    session,
    preview,
    assessment,
    uploading,
    assessing,
    error,
    setError,
    uploadSession,
    runAssessment,
    resetSession,
  } = useAgentSession();

  const [csvFile, setCsvFile] = useState(null);
  const [metadataFile, setMetadataFile] = useState(null);
  const [madmpFile, setMadmpFile] = useState(null);

  // File input refs so clearing a file also resets the native <input> value
  const csvInputRef = useRef(null);
  const madmpInputRef = useRef(null);
  const metadataInputRef = useRef(null);

  // Removes a selected file without triggering the parent <label>'s file picker
  function handleClearFile(event, setter, inputRef) {
    event.preventDefault();
    event.stopPropagation();
    setter(null);
    if (inputRef.current) {
      inputRef.current.value = '';
    }
  }

  // Interactive findings filters & table focus
  const [selectedDimension, setSelectedDimension] = useState('all');
  const [focusedFinding, setFocusedFinding] = useState(null);

  async function handleUpload(event) {
    event.preventDefault();
    if (!csvFile) {
      setError('Please select a CSV file first.');
      return;
    }
    try {
      await uploadSession(csvFile, metadataFile, madmpFile);
      setSelectedDimension('all');
      setFocusedFinding(null);
    } catch {
      // Error state is already handled in context
    }
  }

  async function handleReset() {
    await resetSession();
    setCsvFile(null);
    setMetadataFile(null);
    setMadmpFile(null);
    setSelectedDimension('all');
    setFocusedFinding(null);
  }

  function handleInspectFinding(finding) {
    setFocusedFinding(finding);
    const el = document.getElementById('dataset-preview-section');
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  function handleAskAboutFinding(finding) {
    const rowText = finding.rows?.length ? ` on row(s) ${finding.rows.join(', ')}` : '';
    const colText = finding.column ? ` in column "${finding.column}"` : '';
    const prompt = `Explain finding ${finding.id} (${finding.dimension}: "${finding.issue}"${colText}${rowText}) and show a safe cleaning preview if applicable.`;
    navigate('/agent/chat', { state: { initialPrompt: prompt } });
  }

  const availableDimensions = useMemo(() => {
    if (!assessment?.findings?.length) return [];
    const counts = {};
    for (const f of assessment.findings) {
      counts[f.dimension] = (counts[f.dimension] || 0) + 1;
    }
    return Object.entries(counts);
  }, [assessment]);

  const filteredFindings = useMemo(() => {
    if (!assessment?.findings) return [];
    if (selectedDimension === 'all') return assessment.findings;
    return assessment.findings.filter((f) => f.dimension === selectedDimension);
  }, [assessment, selectedDimension]);

  return (
    <div className="agent-page">
      <header className="page-header">
        <div>
          <span className="eyebrow">[ raise_suite · quality_inspector ]</span>
          <h1>maDMP &amp; Dataset Quality Inspector</h1>
          <p>
            Upload a CSV dataset and optional maDMP / metadata to verify what
            should exist against what actually exists — locally and privately.
          </p>
        </div>
      </header>

      {error && <div className="agent-error">{error}</div>}

      {/* 1. UPLOAD OR ACTIVE SESSION TOOLBAR */}
      {!session ? (
        <section className="agent-card agent-upload-card">
          <div className="upload-intro">
            <h2>Start a Data Quality Session</h2>
            <p className="agent-muted">
              Stream a CSV file to the local workspace. Attach an RDA maDMP or
              FAIR metadata file to enable schema &amp; compliance verification.
            </p>
          </div>

          <form onSubmit={handleUpload} className="upload-form">
            <label className={`dropzone-primary ${csvFile ? 'has-file' : ''}`}>
              <input
                ref={csvInputRef}
                type="file"
                accept=".csv"
                className="sr-only"
                onChange={(e) => setCsvFile(e.target.files?.[0] || null)}
              />
              <div className="dropzone-icon" aria-hidden="true">
                {csvFile ? '✓' : '↑'}
              </div>
              <div className="dropzone-copy">
                <strong>{csvFile ? csvFile.name : 'Choose a CSV dataset'}</strong>
                <span>
                  {csvFile
                    ? `${(csvFile.size / 1024).toFixed(1)} KB · Ready to stream`
                    : 'Required · .csv format (kept local, never sent to cloud)'}
                </span>
              </div>
              <div className="dropzone-right-actions">
                <span className="dropzone-action">{csvFile ? 'Change' : 'Browse'}</span>
                {csvFile && (
                  <button
                    type="button"
                    className="dropzone-remove-btn"
                    onClick={(e) => handleClearFile(e, setCsvFile, csvInputRef)}
                    aria-label="Remove CSV file"
                    title="Remove file"
                  >
                    ✕
                  </button>
                )}
              </div>
            </label>

            <div className="dropzone-optional-row">
              <label className={`dropzone-mini ${madmpFile ? 'has-file' : ''}`}>
                <input
                  ref={madmpInputRef}
                  type="file"
                  accept=".json"
                  className="sr-only"
                  onChange={(e) => setMadmpFile(e.target.files?.[0] || null)}
                />
                <div className="dropzone-mini-copy">
                  <span className="dropzone-mini-tag">Recommended · RDA Standard</span>
                  <strong>{madmpFile ? madmpFile.name : 'maDMP / Schema JSON'}</strong>
                </div>
                <div className="dropzone-right-actions">
                  <span className="dropzone-mini-btn">
                    {madmpFile ? 'Selected' : 'Attach'}
                  </span>
                  {madmpFile && (
                    <button
                      type="button"
                      className="dropzone-remove-btn"
                      onClick={(e) => handleClearFile(e, setMadmpFile, madmpInputRef)}
                      aria-label="Remove maDMP file"
                      title="Remove file"
                    >
                      ✕
                    </button>
                  )}
                </div>
              </label>

              <label className={`dropzone-mini ${metadataFile ? 'has-file' : ''}`}>
                <input
                  ref={metadataInputRef}
                  type="file"
                  accept=".json"
                  className="sr-only"
                  onChange={(e) => setMetadataFile(e.target.files?.[0] || null)}
                />
                <div className="dropzone-mini-copy">
                  <span className="dropzone-mini-tag">Optional · FAIR Context</span>
                  <strong>{metadataFile ? metadataFile.name : 'Metadata JSON'}</strong>
                </div>
                <div className="dropzone-right-actions">
                  <span className="dropzone-mini-btn">
                    {metadataFile ? 'Selected' : 'Attach'}
                  </span>
                  {metadataFile && (
                    <button
                      type="button"
                      className="dropzone-remove-btn"
                      onClick={(e) => handleClearFile(e, setMetadataFile, metadataInputRef)}
                      aria-label="Remove metadata file"
                      title="Remove file"
                    >
                      ✕
                    </button>
                  )}
                </div>
              </label>
            </div>

            <div className="upload-footer">
              <button
                type="submit"
                className="primary-button"
                disabled={uploading || !csvFile}
              >
                {uploading ? 'Uploading...' : 'Upload & Start Session'}
              </button>
            </div>
          </form>
        </section>
      ) : (
        <section className="session-toolbar">
          <div className="session-toolbar-info">
            <span className="session-status-dot" aria-hidden="true" />
            <strong className="session-filename">{session.filename}</strong>
            <span className="session-stat">{session.rowCount} rows</span>
            <span className="session-stat">{session.columnCount} columns</span>
            {session.schemaUploaded && (
              <span className="agent-pill verified">maDMP Linked</span>
            )}
            {session.metadataUploaded && (
              <span className="agent-pill">Metadata</span>
            )}
          </div>

          <div className="session-toolbar-actions">
            <button
              type="button"
              className="primary-button"
              onClick={runAssessment}
              disabled={assessing}
            >
              {assessing ? 'Analyzing...' : 'Run Assessment'}
            </button>
            <button
              type="button"
              className="secondary-button"
              onClick={() => navigate('/agent/chat')}
            >
              Open AI Chat &rarr;
            </button>
            <button
              type="button"
              className="ghost-button"
              onClick={handleReset}
            >
              New Dataset
            </button>
          </div>
        </section>
      )}

      {/* 2. INTERACTIVE CSV PREVIEW TABLE */}
      {session && preview && (
        <DatasetPreviewTable
          preview={preview}
          findings={assessment?.findings || []}
          focusedFinding={focusedFinding}
          onClearFocus={() => setFocusedFinding(null)}
        />
      )}

      {/* 3. AUTONOMOUS ASSESSMENT RESULTS */}
      {session && (
        <section className="agent-card">
          <div className="agent-card-header">
            <div>
              <h2>Autonomous Quality Assessment</h2>
              <p className="agent-muted">
                3-phase pipeline: deterministic baseline, agentic investigation,
                and row-level DataFrame verification.
              </p>
            </div>

            <div className="agent-assess-controls">
              {assessment && (
                <>
                  <button
                    type="button"
                    className="secondary-button"
                    onClick={() => exportAssessmentMarkdown(assessment)}
                  >
                    Export Markdown
                  </button>
                  <button
                    type="button"
                    className="secondary-button"
                    onClick={() => exportAssessmentJson(assessment)}
                  >
                    Export JSON
                  </button>
                </>
              )}
            </div>
          </div>

          {!assessment ? (
            <div className="empty-assessment-box">
              <p className="agent-muted">
                Click <strong>Run Assessment</strong> above to scan for
                completeness, validity, uniqueness, consistency, plausibility,
                and GDPR/maDMP compliance issues — or jump straight into{' '}
                <strong>AI Chat</strong> to explore the dataset interactively.
              </p>
            </div>
          ) : (
            <div>
              {assessment.summary && (
                <div className="agent-summary-box">{assessment.summary}</div>
              )}

              <div className="agent-metrics-row">
                <span className="agent-pill">
                  Findings: {assessment.findings?.length ?? 0}
                </span>
                <span className="agent-pill verified">
                  Verified: {assessment.verification_counts?.verified ?? 0}
                </span>
                <span className="agent-pill rows_only">
                  Rows only: {assessment.verification_counts?.rows_only ?? 0}
                </span>
                <span className="agent-pill unverified">
                  Unverified: {assessment.verification_counts?.unverified ?? 0}
                </span>
                {assessment.elapsed_seconds != null && (
                  <span className="agent-pill">
                    Elapsed: {assessment.elapsed_seconds}s
                  </span>
                )}
              </div>

              {/* Interactive Dimension Filter Bar */}
              {availableDimensions.length > 0 && (
                <div className="dimension-filter-bar" role="tablist" aria-label="Filter findings by dimension">
                  <button
                    type="button"
                    className={`preview-filter-pill ${selectedDimension === 'all' ? 'active' : ''}`}
                    onClick={() => setSelectedDimension('all')}
                  >
                    All ({assessment.findings.length})
                  </button>
                  {availableDimensions.map(([dim, count]) => (
                    <button
                      key={dim}
                      type="button"
                      className={`preview-filter-pill ${selectedDimension === dim ? 'active' : ''}`}
                      onClick={() => setSelectedDimension(dim)}
                    >
                      {dim} ({count})
                    </button>
                  ))}
                </div>
              )}

              {filteredFindings.length === 0 ? (
                <p className="agent-muted">
                  No verified data quality issues match the current filter.
                </p>
              ) : (
                <div className="agent-findings-list">
                  {filteredFindings.map((f) => (
                    <article
                      key={f.id}
                      className={`agent-finding-card ${focusedFinding?.id === f.id ? 'is-focused' : ''}`}
                    >
                      <div className="agent-finding-top">
                        <span className="agent-finding-id">{f.id}</span>
                        <span className="agent-pill">{f.dimension}</span>
                        <span className={`agent-pill ${f.severity}`}>
                          {f.severity}
                        </span>
                        <span className={`agent-pill ${f.verification}`}>
                          {f.verification}
                        </span>
                        {f.origin && (
                          <span className="agent-pill">{f.origin}</span>
                        )}
                      </div>

                      <div className="agent-finding-title">
                        {f.column ? `${f.column} — ` : ''}
                        {f.issue}
                      </div>

                      {f.explanation && (
                        <p className="agent-finding-detail">{f.explanation}</p>
                      )}

                      {f.rows?.length > 0 && (
                        <p className="agent-finding-detail">
                          <strong>Rows:</strong> {f.rows.join(', ')}
                        </p>
                      )}

                      {f.evidence?.length > 0 && (
                        <p className="agent-finding-detail">
                          <strong>Evidence:</strong> {f.evidence.join(', ')}
                        </p>
                      )}

                      {f.recommendation && (
                        <div className="agent-finding-rec">
                          <strong>Recommendation:</strong> {f.recommendation}
                        </div>
                      )}

                      <div className="finding-card-actions">
                        {f.rows?.length > 0 && (
                          <button
                            type="button"
                            className="finding-action-btn"
                            onClick={() => handleInspectFinding(f)}
                          >
                            Inspect in table
                          </button>
                        )}
                        <button
                          type="button"
                          className="finding-action-btn finding-action-btn--primary"
                          onClick={() => handleAskAboutFinding(f)}
                        >
                          Ask AI about {f.id} &rarr;
                        </button>
                      </div>
                    </article>
                  ))}
                </div>
              )}

              {assessment.tool_trace?.length > 0 && (
                <details className="agent-trace">
                  <summary>
                    Tool Trace ({assessment.tool_trace.length} steps)
                  </summary>
                  <div className="agent-trace-list">
                    {assessment.tool_trace.map((step) => (
                      <div key={step.step} className="agent-trace-item">
                        #{step.step} {step.tool}({JSON.stringify(step.arguments)}) —{' '}
                        {step.status} ({step.duration_ms}ms)
                      </div>
                    ))}
                  </div>
                </details>
              )}
            </div>
          )}
        </section>
      )}
    </div>
  );
}
