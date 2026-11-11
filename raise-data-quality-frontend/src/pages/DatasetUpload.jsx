import { useState } from 'react';
import { useDatasets } from '../context/DatasetContext';
import '../styles/DatasetUpload.css';

const categoryLabels = {
  completeness: 'Completeness',
  validity: 'Validity',
  uniqueness: 'Uniqueness',
  consistency: 'Consistency',
  plausibility: 'Plausibility',
};

function getFindings(findings) {
  return Object.entries(findings || {}).map(([category, items]) => ({
    category,
    items: Array.isArray(items) ? items : [],
  }));
}

function FindingCard({ finding }) {
  return (
    <article className="finding-item">
      <div className="finding-icon">
        <span>!</span>
      </div>

      <div className="finding-content">
        <div className="finding-title-row">
          <strong>{finding.issue || 'Data quality issue'}</strong>
          <span className={`source-tag ${finding.source || 'unknown'}`}>
            {finding.source || 'unknown'}
          </span>
        </div>

        <p>{finding.explanation || 'No explanation provided.'}</p>

        <div className="finding-meta">
          <span>
            <span className="meta-label">Row</span>
            {finding.row ?? 'All'}
          </span>
          <span>
            <span className="meta-label">Column</span>
            {finding.column || 'Dataset'}
          </span>
        </div>
      </div>
    </article>
  );
}

export default function DatasetUpload() {
  const { addDataset } = useDatasets();

  const [file, setFile] = useState(null);
  const [pid, setPid] = useState('');
  const [dragging, setDragging] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [uploadMode, setUploadMode] = useState('madmp');
  const [madmpFile, setMadmpFile] = useState(null);

  function handleFile(selectedFile) {
    setError('');
    setResult(null);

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

  async function handleSubmit(event) {
    event.preventDefault();
    setError('');
    setResult(null);

    if (!file) {
      setError('Please upload a CSV file.');
      return;
    }

    if (uploadMode === 'madmp' && !madmpFile) {
      setError('Please upload a maDMP JSON file.');
      return;
    }

    if (uploadMode === 'pid') {
      setError('PID mode is not implemented yet.');
      return;
    }

    const formData = new FormData();
    let endpoint;

    if (uploadMode === 'madmp') {
      formData.append('dataset', file);
      formData.append('madmp', madmpFile);

      endpoint = '/api/ai/analyze';
    } else {
      formData.append('file', file);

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

      // Save successful upload in local history
      addDataset({
        filename: file.name,
        uploadedAt: new Date().toISOString(),
        analysisType: uploadMode,
        status: 'completed',
        totalIssues:
          uploadMode === 'madmp' ? (data.analysis?.totalIssues ?? 0) : null,
        schemaSource: uploadMode === 'madmp' ? data.schemaSource : data.source,
      });
    } catch (err) {
      setError(
        err.message || 'Something went wrong while analyzing the dataset.',
      );
    } finally {
      setLoading(false);
    }
  }

  function handleDownloadMadmp() {
    if (!result?.madmp) {
      setError('The generated maDMP document is not available.');
      return;
    }

    const blob = new Blob([JSON.stringify(result.madmp, null, 2)], {
      type: 'application/json;charset=utf-8',
    });

    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');

    link.href = url;
    link.download = 'suggested-madmp.json';

    document.body.appendChild(link);
    link.click();
    link.remove();

    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  const matches = result?.columnMatches?.columns || [];
  const matchedCount = matches.filter((match) => match.matched).length;

  const matchPercentage = matches.length
    ? Math.round((matchedCount / matches.length) * 100)
    : 0;

  const findings = getFindings(result?.analysis?.findings);
  const totalIssues = result?.analysis?.totalIssues ?? 0;

  return (
    <main className="upload-page">
      <header className="page-header">
        <div className="header-icon">DQ</div>

        <div>
          <span className="eyebrow">RAISE SUITE · DATA QUALITY</span>
          <h1>Dataset Analysis</h1>
          <p>
            Upload your dataset and metadata to identify data quality issues.
          </p>
        </div>
      </header>

      <form className="upload-form" onSubmit={handleSubmit}>
        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 01</span>
              <h2>Metadata source</h2>
              <p>Choose how you want to provide metadata.</p>
            </div>
          </div>

          <div className="upload-mode-grid">
            <label
              className={`mode-option ${uploadMode === 'madmp' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="madmp"
                checked={uploadMode === 'madmp'}
                onChange={(event) => {
                  setUploadMode(event.target.value);
                  setError('');
                  setResult(null);
                }}
              />
              <span className="mode-icon">JSON</span>
              <strong>Upload with maDMP</strong>
              <span>Use an existing maDMP document.</span>
            </label>

            <label
              className={`mode-option ${uploadMode === 'ai' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="ai"
                checked={uploadMode === 'ai'}
                onChange={(event) => {
                  setUploadMode(event.target.value);
                  setError('');
                  setResult(null);
                }}
              />
              <span className="mode-icon">AI</span>
              <strong>AI schema suggestion</strong>
              <span>Generate a schema with AI assistance.</span>
            </label>

            <label
              className={`mode-option ${uploadMode === 'pid' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="pid"
                checked={uploadMode === 'pid'}
                onChange={(event) => {
                  setUploadMode(event.target.value);
                  setError('');
                  setResult(null);
                }}
              />
              <span className="mode-icon">PID</span>
              <strong>Find existing maDMP</strong>
              <span>Search using your RAISE identifier.</span>
            </label>
          </div>
        </section>

        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 02</span>
              <h2>Dataset file</h2>
              <p>Select the CSV file you want to analyze.</p>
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

            <div className="dropzone-icon">↑</div>

            {file ? (
              <>
                <strong>{file.name}</strong>
                <span>
                  {(file.size / 1024).toFixed(1)} KB · CSV file selected
                </span>
                <span className="change-file">Choose another file</span>
              </>
            ) : (
              <>
                <strong>Drop your CSV file here</strong>
                <span>or click to browse your computer</span>
                <span className="file-hint">CSV files only</span>
              </>
            )}
          </label>
        </section>

        {uploadMode === 'madmp' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <span className="section-kicker">STEP 03</span>
                <h2>maDMP document</h2>
                <p>Provide the metadata document for your dataset.</p>
              </div>
            </div>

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
                  <span>maDMP document selected</span>
                </div>
              </div>
            )}
          </section>
        )}

        {uploadMode === 'ai' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <span className="section-kicker">STEP 03</span>
                <h2>AI schema suggestion</h2>
                <p>No metadata file is required.</p>
              </div>
            </div>

            <p className="info-text">
              The AI assistant will analyze your dataset and suggest metadata
              and validation rules for your review.
            </p>
          </section>
        )}

        {uploadMode === 'pid' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <span className="section-kicker">STEP 03</span>
                <h2>Dataset identification</h2>
                <p>Find existing metadata using your RAISE identifier.</p>
              </div>
            </div>

            <label className="field-label" htmlFor="raise-pid">
              RAISE PID
            </label>

            <input
              id="raise-pid"
              className="pid-input"
              type="text"
              placeholder="Enter your RAISE PID"
              value={pid}
              onChange={(event) => setPid(event.target.value)}
            />
          </section>
        )}

        {error && (
          <div className="message error-message" role="alert">
            <strong>Analysis could not be started</strong>
            <p>{error}</p>
          </div>
        )}

        <div className="form-actions">
          <button className="primary-button" type="submit" disabled={loading}>
            {loading ? (
              <>
                <span className="spinner" />
                Analyzing dataset...
              </>
            ) : (
              <>
                Analyze dataset
                <span>→</span>
              </>
            )}
          </button>
        </div>
      </form>

      {result && uploadMode === 'madmp' && (
        <section className="results-section">
          <div className="results-header">
            <div>
              <span className="eyebrow">ANALYSIS REPORT</span>
              <h2>Data Quality Results</h2>
              <p>{result.datasetFilename}</p>
            </div>

            <span className="completed-status">
              <span className="status-dot" />
              Completed
            </span>
          </div>

          <div className="summary-cards">
            <article className="summary-card">
              <span className="summary-label">Total issues</span>
              <strong className="summary-number">{totalIssues}</strong>
              <span className="summary-caption">Quality findings</span>
            </article>

            <article className="summary-card">
              <span className="summary-label">Columns matched</span>
              <strong className="summary-number">
                {matchedCount}/{matches.length}
              </strong>
              <span className="summary-caption">Schema mapping</span>
            </article>

            <article className="summary-card">
              <span className="summary-label">Schema source</span>
              <strong className="summary-value">
                {result.schemaSource === 'MADMP' ? 'maDMP' : 'AI generated'}
              </strong>
              <span className="summary-caption">Metadata origin</span>
            </article>

            <article className="summary-card">
              <span className="summary-label">AI semantic check</span>
              <strong className="summary-value">
                {result.analysis?.aiChecked ? 'Completed' : 'Not completed'}
              </strong>
              <span className="summary-caption">Semantic analysis</span>
            </article>
          </div>

          <section className="result-panel">
            <div className="panel-heading">
              <div>
                <h3>Analysis overview</h3>
                <p>Summary of the dataset quality assessment.</p>
              </div>
            </div>

            <p className="analysis-summary">
              {result.analysis?.summary || 'No analysis summary available.'}
            </p>
          </section>

          <section className="result-panel">
            <div className="panel-heading">
              <div>
                <h3>Column matching</h3>
                <p>Mapping between CSV columns and maDMP schema fields.</p>
              </div>
              <span className="match-count">{matchPercentage}% matched</span>
            </div>

            <div className="match-progress">
              <div style={{ width: `${matchPercentage}%` }} />
            </div>

            <div className="matching-table">
              <div className="matching-row matching-header">
                <span>CSV column</span>
                <span>Schema field</span>
                <span>Confidence</span>
                <span>Status</span>
              </div>

              {matches.map((match, index) => (
                <div className="matching-row" key={`${match.column}-${index}`}>
                  <strong>{match.column}</strong>

                  <span className="schema-field">
                    {match.matched ? match.schemaField : '—'}
                  </span>

                  <span className="confidence">
                    {Math.round((match.confidence || 0) * 100)}%
                  </span>

                  <span
                    className={`match-status ${match.matched ? 'matched' : 'unmatched'}`}
                  >
                    {match.matched ? 'Matched' : 'Unmatched'}
                  </span>
                </div>
              ))}
            </div>
          </section>

          <section className="result-panel">
            <div className="panel-heading">
              <div>
                <h3>Data quality findings</h3>
                <p>Issues grouped by data quality dimension.</p>
              </div>
              <span className="issue-count">{totalIssues} issues</span>
            </div>

            <div className="findings-list">
              {findings.map(({ category, items }) => (
                <details className="finding-category" key={category}>
                  <summary>
                    <span className="category-name">
                      <span className="category-indicator" />
                      {categoryLabels[category] || category}
                    </span>

                    <span
                      className={`category-count ${items.length ? 'has-issues' : ''}`}
                    >
                      {items.length} {items.length === 1 ? 'issue' : 'issues'}
                    </span>

                    <span className="details-chevron">⌄</span>
                  </summary>

                  <div className="category-content">
                    {items.length === 0 ? (
                      <p className="no-findings">No issues found.</p>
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

      {result && uploadMode === 'ai' && (
        <section className="results-section">
          <div className="results-header">
            <div>
              <span className="eyebrow">AI SCHEMA SUGGESTION</span>
              <h2>Schema Suggestion Results</h2>
            </div>

            {result.source === 'ai_suggested' && (
              <button
                type="button"
                className="primary-button"
                onClick={handleDownloadMadmp}
                disabled={!result.madmp}
              >
                Download maDMP
                <span>↓</span>
              </button>
            )}
          </div>

          <div className="result-panel">
            <h3>Suggestion status</h3>

            <p>
              Source: <strong>{result.source}</strong>
            </p>

            <p>
              Requires confirmation:{' '}
              <strong>{result.requiresConfirmation ? 'Yes' : 'No'}</strong>
            </p>
          </div>

          {result.payloadSchema && (
            <div className="result-panel">
              <h3>Payload Schema</h3>
              <pre>{JSON.stringify(result.payloadSchema, null, 2)}</pre>
            </div>
          )}

          {result.rationales?.length > 0 && (
            <div className="result-panel">
              <h3>Field Rationales</h3>
              <pre>{JSON.stringify(result.rationales, null, 2)}</pre>
            </div>
          )}

          {result.adjustments?.length > 0 && (
            <div className="result-panel">
              <h3>Adjustments</h3>
              <pre>{JSON.stringify(result.adjustments, null, 2)}</pre>
            </div>
          )}

          {result.warnings?.length > 0 && (
            <div className="result-panel">
              <h3>Warnings</h3>

              {result.warnings.map((warning, index) => (
                <p key={index}>{warning}</p>
              ))}
            </div>
          )}
        </section>
      )}
    </main>
  );
}
