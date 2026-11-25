import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/DatasetUpload.css';

const categoryLabels = {
  completeness: 'Completeness',
  validity: 'Validity',
  uniqueness: 'Uniqueness',
  consistency: 'Consistency',
  plausibility: 'Plausibility',
};

const categoryDescriptions = {
  completeness: 'Missing values and required schema fields',
  validity: 'Data types, numeric bounds, enums, and patterns',
  uniqueness: 'Duplicate records and primary key integrity',
  consistency: 'Formatting uniformity and structural alignment',
  plausibility: 'Domain realism, unit scales, and statistical outliers',
};

function calculateQualityScore(findingsMap) {
  const all = Object.values(findingsMap || {}).flat();
  if (all.length === 0) return 100;

  let penalty = 0;
  for (const item of all) {
    const weight =
      item.severity === 'high' ? 14 : item.severity === 'medium' ? 7 : 3;
    const occFactor = Math.min(item.occurrences || 1, 5) * 0.4;
    penalty += weight + occFactor;
  }
  return Math.max(12, Math.round(100 - penalty));
}

function QualityGauge({ score }) {
  const radius = 44;
  const circumference = 2 * Math.PI * radius;
  const offset = circumference - (score / 100) * circumference;
  const tone =
    score >= 85 ? 'excellent' : score >= 60 ? 'moderate' : 'critical';
  const label =
    score >= 85 ? 'Healthy' : score >= 60 ? 'Needs Review' : 'Critical Issues';

  return (
    <div className={`quality-gauge ${tone}`}>
      <svg width="110" height="110" viewBox="0 0 110 110">
        <circle className="gauge-bg" cx="55" cy="55" r={radius} />
        <circle
          className="gauge-fill"
          cx="55"
          cy="55"
          r={radius}
          strokeDasharray={circumference}
          strokeDashoffset={offset}
        />
      </svg>
      <div className="gauge-center">
        <strong>{score}%</strong>
        <span>{label}</span>
      </div>
    </div>
  );
}

function FindingCard({ finding }) {
  const isAi = finding.checkType === 'ai';
  const severity = (finding.severity || 'medium').toLowerCase();
  const batchesText =
    Array.isArray(finding.batches) && finding.batches.length > 0
      ? finding.batches.map((b) => `#${b}`).join(', ')
      : 'All';

  return (
    <article className={`finding-item border-${severity}`}>
      <div className={`finding-icon severity-icon-${severity}`}>
        <span>!</span>
      </div>
      <div className="finding-content">
        <div className="finding-title-row">
          <strong>{finding.issue || 'Data quality issue'}</strong>
          <div className="finding-badges">
            <span className={`severity-tag severity-${severity}`}>
              {severity}
            </span>
            <span className={`source-tag ${isAi ? 'ai' : 'java'}`}>
              {isAi ? '✦ AI Check' : '⚙ Deterministic'}
            </span>
          </div>
        </div>

        <p>{finding.explanation || 'No explanation provided.'}</p>

        {Array.isArray(finding.evidence) && finding.evidence.length > 0 && (
          <div className="finding-evidence">
            <span className="meta-label">Evidence</span>
            {finding.evidence.map((val, idx) => (
              <code key={idx} className="evidence-chip">
                {val}
              </code>
            ))}
          </div>
        )}

        {finding.recommendation && (
          <div className="finding-recommendation">
            <strong>Suggested fix:</strong> {finding.recommendation}
          </div>
        )}

        <div className="finding-meta">
          <span>
            <span className="meta-label">Column</span>
            {finding.column || 'Dataset-wide'}
          </span>
          <span>
            <span className="meta-label">Occurrences</span>
            {finding.occurrences ?? 1}
          </span>
          <span>
            <span className="meta-label">Batches</span>
            {batchesText}
          </span>
        </div>
      </div>
    </article>
  );
}

export default function DatasetUpload() {
  const navigate = useNavigate();
  const { addDataset } = useDatasets();

  const [file, setFile] = useState(null);
  const [dragging, setDragging] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [uploadMode, setUploadMode] = useState('analyze');
  const [madmpFile, setMadmpFile] = useState(null);
  const [metadataFile, setMetadataFile] = useState(null);

  // Interactive Filters for Analysis Results
  const [severityFilter, setSeverityFilter] = useState('all');
  const [typeFilter, setTypeFilter] = useState('all');
  const [columnSearch, setColumnSearch] = useState('');
  const [expandAll, setExpandAll] = useState(true);

  // Interactive Editable Schema State (for 'suggest' mode)
  const [editableSchema, setEditableSchema] = useState(null);
  const [copiedJson, setCopiedJson] = useState(false);

  function handleFile(selectedFile) {
    setError('');
    setResult(null);
    setEditableSchema(null);
    if (!selectedFile) return;
    if (!selectedFile.name.toLowerCase().endsWith('.csv')) {
      setError('Please select a CSV file.');
      setFile(null);
      return;
    }
    setFile(selectedFile);
  }

  function handleMadmpFile(selectedFile) {
    setError('');
    setResult(null);
    if (!selectedFile) return;
    if (!selectedFile.name.toLowerCase().endsWith('.json')) {
      setError('Please select a JSON maDMP file.');
      setMadmpFile(null);
      return;
    }
    setMadmpFile(selectedFile);
  }

  function handleMetadataFile(selectedFile) {
    setError('');
    setResult(null);
    if (!selectedFile) return;
    if (!selectedFile.name.toLowerCase().endsWith('.json')) {
      setError('Please select a JSON metadata file.');
      setMetadataFile(null);
      return;
    }
    setMetadataFile(selectedFile);
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setError('');
    setResult(null);
    setEditableSchema(null);

    if (!file) {
      setError('Please upload a CSV file.');
      return;
    }

    const formData = new FormData();
    let endpoint;

    if (uploadMode === 'analyze') {
      formData.append('dataset', file);
      if (madmpFile) formData.append('madmp', madmpFile);
      if (metadataFile) formData.append('metadata', metadataFile);
      endpoint = '/api/ai/analyze';
    } else {
      formData.append('file', file);
      if (madmpFile) formData.append('madmp', madmpFile);
      endpoint = '/api/schema/suggest';
    }

    try {
      setLoading(true);
      const response = await fetch(endpoint, {
        method: 'POST',
        body: formData,
      });

      const data = await response.json();
      if (!response.ok) {
        throw new Error(
          data.error ||
            data.message ||
            `Request failed with status ${response.status}`,
        );
      }

      setResult(data);
      if (uploadMode === 'suggest' && data.payloadSchema) {
        setEditableSchema(JSON.parse(JSON.stringify(data.payloadSchema)));
      }

      const score =
        uploadMode === 'analyze' ? calculateQualityScore(data.findings) : null;

      addDataset({
        filename: file.name,
        uploadedAt: new Date().toISOString(),
        analysisType: uploadMode === 'analyze' ? 'madmp' : 'ai',
        status: 'completed',
        totalIssues: uploadMode === 'analyze' ? (data.totalIssues ?? 0) : null,
        totalOccurrences:
          uploadMode === 'analyze' ? (data.totalOccurrences ?? 0) : null,
        qualityScore: score,
        schemaSource:
          uploadMode === 'analyze'
            ? madmpFile
              ? 'maDMP'
              : 'AI / Metadata'
            : data.source,
        analysisResult: uploadMode === 'analyze' ? data : null,
      });
    } catch (err) {
      setError(
        err.message || 'Something went wrong while analyzing the dataset.',
      );
    } finally {
      setLoading(false);
    }
  }

  // Build updated maDMP object reflecting any user edits in the interactive schema table
  function buildUpdatedMadmp() {
    if (!result) return null;
    const baseMadmp = result.madmp
      ? JSON.parse(JSON.stringify(result.madmp))
      : { dmp: { dataset: [{}] } };

    if (editableSchema) {
      const datasets = baseMadmp?.dmp?.dataset;
      if (Array.isArray(datasets) && datasets.length > 0) {
        if (
          Array.isArray(datasets[0].distribution) &&
          datasets[0].distribution.length > 0
        ) {
          datasets[0].distribution[0].payload_schema = editableSchema;
        } else {
          datasets[0].payload_schema = editableSchema;
        }
      } else {
        baseMadmp.payload_schema = editableSchema;
      }
    }
    return baseMadmp;
  }

  function handleDownloadMadmp() {
    const updated = buildUpdatedMadmp();
    if (!updated) return;
    const blob = new Blob([JSON.stringify(updated, null, 2)], {
      type: 'application/json;charset=utf-8',
    });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${file?.name.replace('.csv', '') || 'suggested'}-madmp.json`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function handleUseGeneratedMadmp() {
    const updated = buildUpdatedMadmp();
    if (!updated) return;
    const jsonBlob = new Blob([JSON.stringify(updated, null, 2)], {
      type: 'application/json',
    });
    const generatedFile = new File([jsonBlob], 'customized-madmp.json', {
      type: 'application/json',
    });
    setMadmpFile(generatedFile);
    setUploadMode('analyze');
    setResult(null);
    setEditableSchema(null);
    setError('');
  }

  function toggleRequiredField(fieldName) {
    if (!editableSchema) return;
    const currentReq = Array.isArray(editableSchema.required)
      ? [...editableSchema.required]
      : [];
    const exists = currentReq.includes(fieldName);
    const nextReq = exists
      ? currentReq.filter((f) => f !== fieldName)
      : [...currentReq, fieldName];
    setEditableSchema({ ...editableSchema, required: nextReq });
  }

  function updatePropertyType(fieldName, newType) {
    if (!editableSchema?.properties?.[fieldName]) return;
    setEditableSchema({
      ...editableSchema,
      properties: {
        ...editableSchema.properties,
        [fieldName]: {
          ...editableSchema.properties[fieldName],
          type: newType,
        },
      },
    });
  }

  function handleCopyJson(obj) {
    navigator.clipboard.writeText(JSON.stringify(obj, null, 2));
    setCopiedJson(true);
    setTimeout(() => setCopiedJson(false), 1800);
  }

  // Filtered findings computation
  const filteredCategories = useMemo(() => {
    if (!result?.findings) return [];
    return Object.entries(result.findings).map(([category, items]) => {
      const list = Array.isArray(items) ? items : [];
      const filtered = list.filter((item) => {
        const matchesSev =
          severityFilter === 'all' ||
          (item.severity || '').toLowerCase() === severityFilter;
        const matchesType =
          typeFilter === 'all' || item.checkType === typeFilter;
        const q = columnSearch.trim().toLowerCase();
        const matchesSearch =
          !q ||
          (item.column || '').toLowerCase().includes(q) ||
          (item.issue || '').toLowerCase().includes(q) ||
          (item.explanation || '').toLowerCase().includes(q);
        return matchesSev && matchesType && matchesSearch;
      });
      return { category, items: filtered, rawCount: list.length };
    });
  }, [result, severityFilter, typeFilter, columnSearch]);

  const totalIssues = result?.totalIssues ?? 0;
  const totalOccurrences = result?.totalOccurrences ?? 0;
  const qualityScore = useMemo(
    () => (result?.findings ? calculateQualityScore(result.findings) : 100),
    [result],
  );

  const allRawItems = Object.values(result?.findings || {}).flat();
  const aiIssuesCount = allRawItems.filter((i) => i.checkType === 'ai').length;
  const detIssuesCount = allRawItems.filter(
    (i) => i.checkType === 'deterministic',
  ).length;
  const visibleIssuesCount = filteredCategories.reduce(
    (acc, c) => acc + c.items.length,
    0,
  );

  return (
    <main className="upload-page">
      <header className="page-header">
        <div className="header-icon">DQ</div>
        <div>
          <span className="eyebrow">RAISE SUITE • DATA QUALITY</span>
          <h1>Dataset Analysis</h1>
          <p>
            Run hybrid deterministic & AI data quality checks or interactively
            build a maDMP schema from your CSV.
          </p>
        </div>
      </header>

      <form className="upload-form" onSubmit={handleSubmit}>
        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 01</span>
              <h2>Workflow mode</h2>
              <p>Select how you want to process your dataset.</p>
            </div>
          </div>

          <div className="upload-mode-grid two-cols">
            <label
              className={`mode-option ${uploadMode === 'analyze' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="analyze"
                checked={uploadMode === 'analyze'}
                onChange={(event) => {
                  setUploadMode(event.target.value);
                  setError('');
                  setResult(null);
                }}
              />
              <span className="mode-icon">DQ</span>
              <strong>Data Quality Analysis</strong>
              <span>
                Evaluate completeness, validity, uniqueness, consistency, and
                plausibility with batch-level tracking.
              </span>
            </label>

            <label
              className={`mode-option ${uploadMode === 'suggest' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="suggest"
                checked={uploadMode === 'suggest'}
                onChange={(event) => {
                  setUploadMode(event.target.value);
                  setError('');
                  setResult(null);
                }}
              />
              <span className="mode-icon">maDMP</span>
              <strong>Generate maDMP Schema</strong>
              <span>
                Infer validation rules with AI, customize required fields, and
                export or apply to analysis.
              </span>
            </label>
          </div>
        </section>

        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 02</span>
              <h2>Dataset file</h2>
              <p>Drag & drop or browse your CSV dataset.</p>
            </div>
          </div>

          <label
            className={`dropzone ${dragging ? 'dragging' : ''} ${file ? 'has-file' : ''}`}
            onDragOver={(event) => {
              event.preventDefault();
              setDragging(true);
            }}
            onDragLeave={() => setDragging(false)}
            onDrop={(event) => {
              event.preventDefault();
              setDragging(false);
              handleFile(event.dataTransfer.files[0]);
            }}
          >
            <input
              type="file"
              accept=".csv,text/csv"
              onChange={(event) => handleFile(event.target.files[0])}
              hidden
            />
            <div className="dropzone-icon">{file ? '✓' : '↑'}</div>
            {file ? (
              <>
                <strong>{file.name}</strong>
                <span>
                  {(file.size / 1024).toFixed(1)} KB • Ready for processing
                </span>
                <span className="change-file">Replace CSV file</span>
              </>
            ) : (
              <>
                <strong>Drop your CSV file here</strong>
                <span>or click to browse your computer</span>
                <span className="file-hint">CSV format only</span>
              </>
            )}
          </label>
        </section>

        {uploadMode === 'analyze' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <span className="section-kicker">STEP 03</span>
                <h2>Context & Validation Rules (Optional)</h2>
                <p>
                  Attach a maDMP schema and/or dataset metadata JSON for deeper
                  semantic and structural checks.
                </p>
              </div>
            </div>

            <div className="optional-files-grid">
              <div>
                <label className="field-label" htmlFor="madmp-file">
                  maDMP JSON file
                </label>
                <input
                  id="madmp-file"
                  className="madmp-file-input"
                  type="file"
                  accept=".json,application/json"
                  onChange={(event) => handleMadmpFile(event.target.files[0])}
                />
                {madmpFile && (
                  <div className="selected-file">
                    <span className="selected-file-icon">JSON</span>
                    <div>
                      <strong>{madmpFile.name}</strong>
                      <span>maDMP schema attached</span>
                    </div>
                    <button
                      type="button"
                      className="remove-file-btn"
                      onClick={() => setMadmpFile(null)}
                      title="Remove file"
                    >
                      ✕
                    </button>
                  </div>
                )}
              </div>

              <div>
                <label className="field-label" htmlFor="metadata-file">
                  Dataset Metadata JSON
                </label>
                <input
                  id="metadata-file"
                  className="madmp-file-input"
                  type="file"
                  accept=".json,application/json"
                  onChange={(event) =>
                    handleMetadataFile(event.target.files[0])
                  }
                />
                {metadataFile && (
                  <div className="selected-file">
                    <span className="selected-file-icon">META</span>
                    <div>
                      <strong>{metadataFile.name}</strong>
                      <span>Metadata context attached</span>
                    </div>
                    <button
                      type="button"
                      className="remove-file-btn"
                      onClick={() => setMetadataFile(null)}
                      title="Remove file"
                    >
                      ✕
                    </button>
                  </div>
                )}
              </div>
            </div>
          </section>
        )}

        {error && (
          <div className="message error-message" role="alert">
            <strong>Action could not be completed</strong>
            <p>{error}</p>
          </div>
        )}

        <div className="form-actions">
          <button className="primary-button" type="submit" disabled={loading}>
            {loading ? (
              <>
                <span className="spinner" />
                {uploadMode === 'analyze'
                  ? 'Running Hybrid Analysis...'
                  : 'Inferring Schema...'}
              </>
            ) : (
              <>
                {uploadMode === 'analyze'
                  ? 'Run Quality Analysis'
                  : 'Generate maDMP Schema'}
                <span>→</span>
              </>
            )}
          </button>
        </div>
      </form>

      {/* ==================== ANALYSIS RESULTS ==================== */}
      {result && uploadMode === 'analyze' && (
        <section className="results-section">
          <div className="results-header">
            <div>
              <span className="eyebrow">HYBRID QUALITY REPORT</span>
              <h2>Data Quality Assessment</h2>
              <p>
                File: <strong>{file?.name}</strong>
              </p>
            </div>
            <div className="header-action-group">
              <button
                type="button"
                className="secondary-button"
                onClick={() => handleCopyJson(result)}
              >
                {copiedJson ? '✓ Copied JSON' : 'Copy JSON'}
              </button>
              <button
                type="button"
                className="secondary-button"
                onClick={() => navigate('/reports')}
              >
                Export Report
              </button>
              <span className="completed-status">
                <span className="status-dot" />
                Completed
              </span>
            </div>
          </div>

          {/* Score + KPI Cards */}
          <div className="overview-grid">
            <article className="summary-card score-card">
              <QualityGauge score={qualityScore} />
              <div className="score-details">
                <span className="summary-label">Overall Health Score</span>
                <p>
                  Calculated from issue severity and affected cell density
                  across all 5 dimensions.
                </p>
              </div>
            </article>

            <article className="summary-card">
              <span className="summary-label">Distinct Issues</span>
              <strong className="summary-number">{totalIssues}</strong>
              <span className="summary-caption">
                {totalOccurrences} total occurrences
              </span>
            </article>

            <article className="summary-card">
              <span className="summary-label">Deterministic</span>
              <strong className="summary-number">{detIssuesCount}</strong>
              <span className="summary-caption">Rule & schema checks</span>
            </article>

            <article className="summary-card">
              <span className="summary-label">AI Semantic</span>
              <strong className="summary-number">{aiIssuesCount}</strong>
              <span className="summary-caption">Plausibility & context</span>
            </article>
          </div>

          {/* Interactive Filter Toolbar */}
          <section className="result-panel">
            <div className="panel-heading">
              <div>
                <h3>Findings Explorer</h3>
                <p>
                  Filter defects by severity, detection engine, or column name.
                </p>
              </div>
              <div className="toolbar-controls">
                <button
                  type="button"
                  className="chip-btn"
                  onClick={() => setExpandAll((prev) => !prev)}
                >
                  {expandAll ? 'Collapse All' : 'Expand All'}
                </button>
                <span className="issue-count">
                  Showing {visibleIssuesCount} of {totalIssues}
                </span>
              </div>
            </div>

            <div className="filter-bar">
              <div className="filter-group">
                <span className="filter-label">Severity:</span>
                {['all', 'high', 'medium', 'low'].map((sev) => (
                  <button
                    key={sev}
                    type="button"
                    className={`filter-pill ${severityFilter === sev ? 'active' : ''}`}
                    onClick={() => setSeverityFilter(sev)}
                  >
                    {sev.toUpperCase()}
                  </button>
                ))}
              </div>

              <div className="filter-group">
                <span className="filter-label">Engine:</span>
                {[
                  { id: 'all', label: 'All' },
                  { id: 'ai', label: '✦ AI' },
                  { id: 'deterministic', label: '⚙ Deterministic' },
                ].map((eng) => (
                  <button
                    key={eng.id}
                    type="button"
                    className={`filter-pill ${typeFilter === eng.id ? 'active' : ''}`}
                    onClick={() => setTypeFilter(eng.id)}
                  >
                    {eng.label}
                  </button>
                ))}
              </div>

              <input
                type="search"
                className="filter-search"
                placeholder="Filter by column or keyword..."
                value={columnSearch}
                onChange={(e) => setColumnSearch(e.target.value)}
              />
            </div>

            <div className="findings-list">
              {filteredCategories.map(({ category, items, rawCount }) => (
                <details
                  className="finding-category"
                  key={category}
                  open={expandAll && items.length > 0}
                >
                  <summary>
                    <div className="category-title-block">
                      <span className="category-name">
                        <span
                          className={`category-indicator ${rawCount > 0 ? 'warn' : 'ok'}`}
                        />
                        {categoryLabels[category] || category}
                      </span>
                      <small className="category-sub">
                        {categoryDescriptions[category]}
                      </small>
                    </div>
                    <span
                      className={`category-count ${items.length ? 'has-issues' : ''}`}
                    >
                      {items.length} {items.length === 1 ? 'issue' : 'issues'}
                    </span>
                    <span className="details-chevron">⌄</span>
                  </summary>
                  <div className="category-content">
                    {items.length === 0 ? (
                      <p className="no-findings">
                        {rawCount === 0
                          ? '✓ No defects detected in this dimension.'
                          : 'No issues match your current filters.'}
                      </p>
                    ) : (
                      items.map((finding, index) => (
                        <FindingCard
                          finding={finding}
                          key={`${category}-${index}`}
                        />
                      ))
                    )}
                  </div>
                </details>
              ))}
            </div>
          </section>
        </section>
      )}

      {/* ==================== INTERACTIVE SCHEMA SUGGESTION ==================== */}
      {result && uploadMode === 'suggest' && (
        <section className="results-section">
          <div className="results-header">
            <div>
              <span className="eyebrow">INTERACTIVE maDMP BUILDER</span>
              <h2>Generated Payload Schema</h2>
              <p>
                Review and fine-tune field types or required constraints before
                exporting.
              </p>
            </div>
            <div className="header-action-group">
              <button
                type="button"
                className="secondary-button"
                onClick={handleUseGeneratedMadmp}
              >
                Use in Quality Analysis →
              </button>
              <button
                type="button"
                className="primary-button"
                onClick={handleDownloadMadmp}
              >
                Download maDMP JSON
                <span>↓</span>
              </button>
            </div>
          </div>

          {editableSchema?.properties && (
            <section className="result-panel">
              <div className="panel-heading">
                <div>
                  <h3>Interactive Field Constraints</h3>
                  <p>
                    Toggle required columns or adjust inferred types directly.
                  </p>
                </div>
                <span className="match-count">
                  {Object.keys(editableSchema.properties).length} fields
                </span>
              </div>

              <div className="schema-editor-table">
                <div className="schema-editor-row schema-editor-header">
                  <span>Field Name</span>
                  <span>Data Type</span>
                  <span>Constraints</span>
                  <span>Required</span>
                </div>
                {Object.entries(editableSchema.properties).map(
                  ([fieldName, prop]) => {
                    const isReq = (editableSchema.required || []).includes(
                      fieldName,
                    );
                    const constraints = [];
                    if (prop.minimum !== undefined)
                      constraints.push(`min: ${prop.minimum}`);
                    if (prop.maximum !== undefined)
                      constraints.push(`max: ${prop.maximum}`);
                    if (Array.isArray(prop.enum))
                      constraints.push(`enum (${prop.enum.length})`);
                    if (prop.pattern) constraints.push(`pattern`);

                    return (
                      <div className="schema-editor-row" key={fieldName}>
                        <div>
                          <strong>{fieldName}</strong>
                          {prop.description && (
                            <small className="field-desc">
                              {prop.description}
                            </small>
                          )}
                        </div>

                        <select
                          className="inline-type-select"
                          value={prop.type || 'string'}
                          onChange={(e) =>
                            updatePropertyType(fieldName, e.target.value)
                          }
                        >
                          <option value="string">string</option>
                          <option value="number">number</option>
                          <option value="integer">integer</option>
                          <option value="boolean">boolean</option>
                        </select>

                        <div className="constraint-tags">
                          {constraints.length > 0 ? (
                            constraints.map((c, idx) => (
                              <span key={idx} className="evidence-chip">
                                {c}
                              </span>
                            ))
                          ) : (
                            <span className="muted-dash">—</span>
                          )}
                        </div>

                        <label className="toggle-switch">
                          <input
                            type="checkbox"
                            checked={isReq}
                            onChange={() => toggleRequiredField(fieldName)}
                          />
                          <span className="toggle-slider" />
                        </label>
                      </div>
                    );
                  },
                )}
              </div>
            </section>
          )}

          <div className="result-panel">
            <div className="panel-heading">
              <div>
                <h3>Live maDMP JSON Preview</h3>
                <p>Reflects your interactive edits above.</p>
              </div>
              <button
                type="button"
                className="chip-btn"
                onClick={() => handleCopyJson(buildUpdatedMadmp())}
              >
                {copiedJson ? '✓ Copied' : 'Copy JSON'}
              </button>
            </div>
            <pre>{JSON.stringify(buildUpdatedMadmp(), null, 2)}</pre>
          </div>
        </section>
      )}
    </main>
  );
}
