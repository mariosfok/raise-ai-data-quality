import { useState } from 'react';
import {
  uploadAgentDataset,
  assessAgentDatasetStream,
  askAgentQuestion,
  getAgentDatasetPreview,
  connectDatabase,
  uploadDatabaseTableToAgent,
  deleteAgentDataset,
} from '../api/agentApi';
import DatasetPreviewTable from '../components/agent/DatasetPreviewTable';
import {
  exportAssessmentJson,
  exportAssessmentMarkdown,
} from '../utils/reportExport';
import '../styles/AiAgent.css';

const QUICK_PROMPTS = [
  'Which rows have missing values and what do you recommend?',
  'Are there duplicate rows or numeric outliers in this dataset?',
  'Give me a short summary of the dataset quality.',
];

export default function AiAgent() {
  // Source mode: "csv" or "database"
  const [sourceMode, setSourceMode] = useState('csv');

  // File inputs
  const [csvFile, setCsvFile] = useState(null);
  const [metadataFile, setMetadataFile] = useState(null);
  const [madmpFile, setMadmpFile] = useState(null);

  // Database import state
  const [dbConfig, setDbConfig] = useState({
    dbType: 'postgresql',
    host: 'localhost',
    port: 5432,
    databaseName: '',
    schema: 'public',
    username: 'postgres',
    password: '',
  });
  const [dbConnecting, setDbConnecting] = useState(false);
  const [dbInfo, setDbInfo] = useState(null);
  const [selectedTable, setSelectedTable] = useState('');
  const [rowLimit, setRowLimit] = useState(1000);

  // Active backend session & preview table
  const [session, setSession] = useState(null);
  const [preview, setPreview] = useState(null);

  // Autonomous assessment state
  const [includeJavaHints, setIncludeJavaHints] = useState(true);
  const [assessment, setAssessment] = useState(null);
  const [livePhase, setLivePhase] = useState('');
  const [liveSteps, setLiveSteps] = useState([]);

  // Chat state
  const [messages, setMessages] = useState([]);
  const [question, setQuestion] = useState('');

  // Loading & error flags
  const [uploading, setUploading] = useState(false);
  const [assessing, setAssessing] = useState(false);
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState('');

  async function handleUpload(event) {
    event.preventDefault();
    if (!csvFile) {
      setError('Please select a CSV file first.');
      return;
    }

    setError('');
    setUploading(true);
    try {
      const data = await uploadAgentDataset(csvFile, metadataFile, madmpFile);
      setSession(data);
      setAssessment(null);
      setMessages([]);
      try {
        const previewData = await getAgentDatasetPreview(data.sessionId, 100);
        setPreview(previewData);
      } catch {
        setPreview(null);
      }
    } catch (err) {
      setError(err.message);
    } finally {
      setUploading(false);
    }
  }

  async function handleDbConnect(event) {
    event.preventDefault();
    setError('');
    setDbConnecting(true);
    setDbInfo(null);
    setSelectedTable('');

    try {
      const payload = {
        ...dbConfig,
        port: dbConfig.port ? Number(dbConfig.port) : null,
      };
      const result = await connectDatabase(payload);
      setDbInfo(result);
      if (result.tables?.length > 0) {
        setSelectedTable(result.tables[0].tableName);
      }
    } catch (err) {
      setError(err.message);
    } finally {
      setDbConnecting(false);
    }
  }

  async function handleDbUpload() {
    if (!selectedTable) {
      setError('Please select a database table first.');
      return;
    }

    setError('');
    setUploading(true);
    try {
      const payload = {
        ...dbConfig,
        port: dbConfig.port ? Number(dbConfig.port) : null,
      };
      const data = await uploadDatabaseTableToAgent(payload, selectedTable, Number(rowLimit) || 1000);
      setSession(data);
      setAssessment(null);
      setMessages([]);
      try {
        const previewData = await getAgentDatasetPreview(data.sessionId, 100);
        setPreview(previewData);
      } catch {
        setPreview(null);
      }
    } catch (err) {
      setError(err.message);
    } finally {
      setUploading(false);
    }
  }

  function handleDbTypeChange(newType) {
    const defaultPort = newType === 'postgresql' ? 5432 : newType === 'sqlite' ? '' : 3306;
    setDbConfig((prev) => ({
      ...prev,
      dbType: newType,
      port: defaultPort,
      schema: newType === 'postgresql' ? 'public' : '',
    }));
  }

  async function handleResetSession() {
    if (session?.sessionId) {
      try {
        await deleteAgentDataset(session.sessionId);
      } catch {
        // Ignore cleanup errors if the session already expired.
      }
    }
    setSession(null);
    setPreview(null);
    setAssessment(null);
    setLivePhase('');
    setLiveSteps([]);
    setMessages([]);
    setQuestion('');
    setError('');
  }

  async function handleAssess() {
    if (!session?.sessionId) return;

    setError('');
    setAssessing(true);
    setAssessment(null);
    setLivePhase('Connecting to AI Agent stream...');
    setLiveSteps([]);

    try {
      const report = await assessAgentDatasetStream(
        session.sessionId,
        includeJavaHints,
        (eventName, payload) => {
          if (eventName === 'phase') {
            setLivePhase(payload.message || payload.phase);
          } else if (eventName === 'tool_start') {
            setLiveSteps((prev) => [
              ...prev,
              {
                step: payload.step,
                tool: payload.tool,
                arguments: payload.arguments,
                status: 'running',
                duration_ms: null,
              },
            ]);
          } else if (eventName === 'tool_done') {
            setLiveSteps((prev) => {
              const exists = prev.some((s) => s.step === payload.step);
              if (!exists) return [...prev, payload];
              return prev.map((s) => (s.step === payload.step ? payload : s));
            });
          }
        },
      );
      setAssessment(report);
      setLivePhase('');
    } catch (err) {
      setError(err.message);
      setLivePhase('');
    } finally {
      setAssessing(false);
    }
  }

  async function sendQuestion(text) {
    const trimmed = text.trim();
    if (!trimmed || !session?.sessionId || asking) return;

    setError('');
    setAsking(true);
    setMessages((prev) => [...prev, { role: 'user', content: trimmed }]);
    setQuestion('');

    try {
      const reply = await askAgentQuestion(session.sessionId, trimmed);
      setMessages((prev) => [
        ...prev,
        {
          role: 'assistant',
          content: reply.answer,
          toolTrace: reply.toolTrace || [],
          elapsedSeconds: reply.elapsedSeconds,
        },
      ]);
    } catch (err) {
      setError(err.message);
    } finally {
      setAsking(false);
    }
  }

  function handleChatSubmit(event) {
    event.preventDefault();
    sendQuestion(question);
  }

  return (
    <div className="agent-page">
      <header className="page-header">
        <div>
          <span className="eyebrow">AUTONOMOUS DATA QUALITY &amp; CHAT</span>
          <h1>AI Data Quality Agent</h1>
          <p>
            Upload a CSV dataset (plus optional metadata / maDMP) for autonomous
            data quality assessment and interactive analysis.
          </p>
        </div>
      </header>

      {error && <div className="agent-error">{error}</div>}

      {/* 1. UPLOAD / ACTIVE SESSION */}
      <section className="agent-card">
        <div className="agent-card-header">
          <h2>1. Dataset Session</h2>
          {session && (
            <button
              type="button"
              className="secondary-button"
              onClick={handleResetSession}
            >
              New Dataset
            </button>
          )}
        </div>

        {!session ? (
          <div>
            <div className="agent-source-tabs">
              <button
                type="button"
                className={`agent-tab-btn ${sourceMode === 'csv' ? 'active' : ''}`}
                onClick={() => {
                  setSourceMode('csv');
                  setError('');
                }}
              >
                Upload CSV File
              </button>
              <button
                type="button"
                className={`agent-tab-btn ${sourceMode === 'database' ? 'active' : ''}`}
                onClick={() => {
                  setSourceMode('database');
                  setError('');
                }}
              >
                Import from Database
              </button>
            </div>

            {sourceMode === 'csv' ? (
              <form onSubmit={handleUpload}>
                <div className="agent-upload-grid">
                  <label className="agent-file-field">
                    Dataset CSV (required)
                    <input
                      type="file"
                      accept=".csv"
                      onChange={(e) => setCsvFile(e.target.files?.[0] || null)}
                    />
                  </label>

                  <label className="agent-file-field">
                    Metadata JSON (optional)
                    <input
                      type="file"
                      accept=".json"
                      onChange={(e) => setMetadataFile(e.target.files?.[0] || null)}
                    />
                  </label>

                  <label className="agent-file-field">
                    maDMP / Schema JSON (optional)
                    <input
                      type="file"
                      accept=".json"
                      onChange={(e) => setMadmpFile(e.target.files?.[0] || null)}
                    />
                  </label>
                </div>

                <button
                  type="submit"
                  className="primary-button"
                  disabled={uploading || !csvFile}
                >
                  {uploading ? 'Uploading...' : 'Upload to AI Agent'}
                </button>
              </form>
            ) : (
              <div className="agent-db-panel">
                <form onSubmit={handleDbConnect}>
                  <div className="agent-db-grid">
                    <label className="agent-file-field">
                      Database Type
                      <select
                        className="agent-text-input"
                        value={dbConfig.dbType}
                        onChange={(e) => handleDbTypeChange(e.target.value)}
                      >
                        <option value="postgresql">PostgreSQL</option>
                        <option value="mysql">MySQL</option>
                        <option value="mariadb">MariaDB</option>
                        <option value="sqlite">SQLite</option>
                      </select>
                    </label>

                    {dbConfig.dbType !== 'sqlite' && (
                      <>
                        <label className="agent-file-field">
                          Host
                          <input
                            type="text"
                            className="agent-text-input"
                            value={dbConfig.host}
                            onChange={(e) => setDbConfig({ ...dbConfig, host: e.target.value })}
                            placeholder="localhost"
                          />
                        </label>

                        <label className="agent-file-field">
                          Port
                          <input
                            type="number"
                            className="agent-text-input"
                            value={dbConfig.port}
                            onChange={(e) => setDbConfig({ ...dbConfig, port: e.target.value })}
                          />
                        </label>
                      </>
                    )}

                    <label className="agent-file-field">
                      {dbConfig.dbType === 'sqlite' ? 'SQLite File Path' : 'Database Name'}
                      <input
                        type="text"
                        className="agent-text-input"
                        value={dbConfig.databaseName}
                        onChange={(e) => setDbConfig({ ...dbConfig, databaseName: e.target.value })}
                        placeholder={dbConfig.dbType === 'sqlite' ? 'C:/data/sample.db' : 'research_db'}
                        required
                      />
                    </label>

                    {dbConfig.dbType === 'postgresql' && (
                      <label className="agent-file-field">
                        Schema (optional)
                        <input
                          type="text"
                          className="agent-text-input"
                          value={dbConfig.schema}
                          onChange={(e) => setDbConfig({ ...dbConfig, schema: e.target.value })}
                          placeholder="public"
                        />
                      </label>
                    )}

                    <label className="agent-file-field">
                      Username
                      <input
                        type="text"
                        className="agent-text-input"
                        value={dbConfig.username}
                        onChange={(e) => setDbConfig({ ...dbConfig, username: e.target.value })}
                        required
                      />
                    </label>

                    <label className="agent-file-field">
                      Password
                      <input
                        type="password"
                        className="agent-text-input"
                        value={dbConfig.password}
                        onChange={(e) => setDbConfig({ ...dbConfig, password: e.target.value })}
                      />
                    </label>
                  </div>

                  <button
                    type="submit"
                    className="secondary-button"
                    disabled={dbConnecting}
                  >
                    {dbConnecting ? 'Connecting...' : 'Connect & List Tables'}
                  </button>
                </form>

                {dbInfo && (
                  <div className="agent-db-tables-box">
                    <div className="agent-pill verified">
                      Connected: {dbInfo.databaseProductName} ({dbInfo.tables?.length || 0} tables)
                    </div>

                    {dbInfo.tables?.length > 0 ? (
                      <div className="agent-db-load-row">
                        <label className="agent-file-field">
                          Select Table
                          <select
                            className="agent-text-input"
                            value={selectedTable}
                            onChange={(e) => setSelectedTable(e.target.value)}
                          >
                            {dbInfo.tables.map((t) => (
                              <option key={t.tableName} value={t.tableName}>
                                {t.tableName} ({t.columns?.length || 0} cols)
                              </option>
                            ))}
                          </select>
                        </label>

                        <label className="agent-file-field">
                          Row Limit
                          <input
                            type="number"
                            className="agent-text-input"
                            min="1"
                            max="50000"
                            value={rowLimit}
                            onChange={(e) => setRowLimit(e.target.value)}
                          />
                        </label>

                        <button
                          type="button"
                          className="primary-button"
                          onClick={handleDbUpload}
                          disabled={uploading || !selectedTable}
                        >
                          {uploading ? 'Loading Table...' : 'Load Table to AI Agent'}
                        </button>
                      </div>
                    ) : (
                      <p className="agent-muted">No tables found in this database/schema.</p>
                    )}
                  </div>
                )}
              </div>
            )}
          </div>
        ) : (
          <div className="agent-session-bar">
            <div className="agent-session-meta">
              <span><strong>File:</strong> {session.filename}</span>
              <span><strong>Rows:</strong> {session.rowCount}</span>
              <span><strong>Columns:</strong> {session.columnCount}</span>
              <span><strong>Java Hints:</strong> {session.javaFindingsCount ?? 0}</span>
              {session.metadataUploaded && <span className="agent-pill">Metadata</span>}
              {session.schemaUploaded && <span className="agent-pill">maDMP / Schema</span>}
            </div>
          </div>
        )}
      </section>

      {/* CSV PREVIEW TABLE WITH HIGHLIGHTED ISSUES */}
      {session && preview && (
        <DatasetPreviewTable
          preview={preview}
          findings={assessment?.findings || []}
        />
      )}

      {/* 2. AUTONOMOUS ASSESSMENT */}
      {session && (
        <section className="agent-card">
          <div className="agent-card-header">
            <div>
              <h2>2. Autonomous Quality Assessment</h2>
              <p className="agent-muted">
                Runs baseline checks, investigates anomalies, and verifies findings against the CSV data.
              </p>
            </div>

            <div className="agent-assess-controls">
              <label className="agent-checkbox">
                <input
                  type="checkbox"
                  checked={includeJavaHints}
                  onChange={(e) => setIncludeJavaHints(e.target.checked)}
                />
                Include Java hints
              </label>

              <button
                type="button"
                className="primary-button"
                onClick={handleAssess}
                disabled={assessing}
              >
                {assessing ? 'Analyzing...' : 'Run Assessment'}
              </button>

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

          {assessing && (
            <div className="agent-live-feed">
              <div className="agent-live-phase">
                <span className="agent-pulse-dot" />
                <span>{livePhase || 'Running autonomous assessment...'}</span>
              </div>
              {liveSteps.length > 0 && (
                <div className="agent-trace-list">
                  {liveSteps.map((step) => (
                    <div
                      key={step.step}
                      className={`agent-trace-item live-step-${step.status}`}
                    >
                      {step.status === 'running' ? '⟳' : step.status === 'error' ? '✕' : '✓'}{' '}
                      #{step.step} {step.tool}({JSON.stringify(step.arguments)})
                      {step.duration_ms != null
                        ? ` — ${step.status} (${step.duration_ms}ms)`
                        : ' — running...'}
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {assessment && (
            <div>
              {assessment.summary && (
                <div className="agent-summary-box">{assessment.summary}</div>
              )}

              <div className="agent-metrics-row">
                <span className="agent-pill">
                  Findings: {assessment.findings?.length || 0}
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

              <div className="agent-findings-list">
                {(assessment.findings || []).map((f) => (
                  <article key={f.id} className="agent-finding-card">
                    <div className="agent-finding-top">
                      <span className="agent-finding-id">{f.id}</span>
                      <span className="agent-pill">{f.dimension}</span>
                      <span className={`agent-pill ${f.severity}`}>{f.severity}</span>
                      <span className={`agent-pill ${f.verification}`}>
                        {f.verification}
                      </span>
                    </div>

                    <div className="agent-finding-title">
                      {f.column ? `${f.column} — ${f.issue}` : f.issue}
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
                  </article>
                ))}
              </div>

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

      {/* 3. INTERACTIVE CHAT */}
      {session && (
        <section className="agent-card">
          <div className="agent-card-header">
            <div>
              <h2>3. Interactive AI Analyst Chat</h2>
              <p className="agent-muted">
                Ask natural-language questions about the uploaded dataset.
              </p>
            </div>
          </div>

          <div className="agent-quick-prompts">
            {QUICK_PROMPTS.map((prompt) => (
              <button
                key={prompt}
                type="button"
                className="agent-quick-btn"
                disabled={asking}
                onClick={() => sendQuestion(prompt)}
              >
                {prompt}
              </button>
            ))}
          </div>

          <div className="agent-chat-messages">
            {messages.length === 0 ? (
              <p className="agent-muted">
                No messages yet. Pick a quick prompt above or type your own question below.
              </p>
            ) : (
              messages.map((msg, index) => (
                <div key={index} className={`agent-msg ${msg.role}`}>
                  <div>{msg.content}</div>
                  {msg.toolTrace?.length > 0 && (
                    <details className="agent-trace">
                      <summary>
                        Tools used ({msg.toolTrace.length})
                        {msg.elapsedSeconds != null ? ` • ${msg.elapsedSeconds}s` : ''}
                      </summary>
                      <div className="agent-trace-list">
                        {msg.toolTrace.map((step) => (
                          <div key={step.step} className="agent-trace-item">
                            #{step.step} {step.tool}({JSON.stringify(step.arguments)}) —{' '}
                            {step.status} ({step.duration_ms}ms)
                          </div>
                        ))}
                      </div>
                    </details>
                  )}
                </div>
              ))
            )}
            {asking && (
              <div className="agent-msg assistant">
                The AI Agent is running analysis tools and preparing an answer...
              </div>
            )}
          </div>

          <form className="agent-chat-form" onSubmit={handleChatSubmit}>
            <input
              type="text"
              className="agent-chat-input"
              placeholder="Ask a question about the dataset..."
              value={question}
              onChange={(e) => setQuestion(e.target.value)}
              disabled={asking}
            />
            <button
              type="submit"
              className="primary-button"
              disabled={asking || !question.trim()}
            >
              Send
            </button>
          </form>
        </section>
      )}
    </div>
  );
}
