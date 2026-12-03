import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/DatasetUpload.css';

const DRAFT_STORAGE_KEY = 'raise-madmp-schema-draft';

// Safely restores the last generated maDMP draft and CSV metadata after a page refresh
function loadSavedDraft() {
  try {
    const raw = localStorage.getItem(DRAFT_STORAGE_KEY);
    if (!raw) return null;
    return JSON.parse(raw);
  } catch {
    return null;
  }
}

export default function DatasetUpload() {
  const navigate = useNavigate();
  const { addDataset } = useDatasets();
  const [initialDraft] = useState(loadSavedDraft);

  // Uploaded CSV file and optional existing maDMP template
  const [file, setFile] = useState(null);
  const [madmpFile, setMadmpFile] = useState(null);
  const [savedFileMeta, setSavedFileMeta] = useState(initialDraft?.fileMeta || null);
  const [savedMadmpName, setSavedMadmpName] = useState(initialDraft?.madmpName || null);
  const [dragging, setDragging] = useState(false);

  // Request status and generated schema state (restored across page refreshes)
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(initialDraft?.result || null);
  const [editableSchema, setEditableSchema] = useState(initialDraft?.editableSchema || null);
  const [copiedJson, setCopiedJson] = useState(false);

  // Raw JSON editor state for direct Human-in-the-Loop maDMP customization
  const [isEditingJson, setIsEditingJson] = useState(false);
  const [jsonDraft, setJsonDraft] = useState('');
  const [jsonError, setJsonError] = useState('');

  // Persist CSV metadata, generated result, and interactive edits to localStorage
  useEffect(() => {
    try {
      if (!savedFileMeta && !result && !editableSchema) {
        localStorage.removeItem(DRAFT_STORAGE_KEY);
        return;
      }
      localStorage.setItem(
        DRAFT_STORAGE_KEY,
        JSON.stringify({
          fileMeta: savedFileMeta,
          madmpName: savedMadmpName,
          result,
          editableSchema,
        }),
      );
    } catch {
      // Ignore storage quota or private-mode errors
    }
  }, [savedFileMeta, savedMadmpName, result, editableSchema]);

  function handleFile(selectedFile) {
    setError('');
    setResult(null);
    setEditableSchema(null);
    if (!selectedFile) return;
    if (!selectedFile.name.toLowerCase().endsWith('.csv')) {
      setError('Please select a CSV file.');
      setFile(null);
      setSavedFileMeta(null);
      return;
    }
    setFile(selectedFile);
    setSavedFileMeta({ name: selectedFile.name, size: selectedFile.size });
  }

  function handleMadmpFile(selectedFile) {
    setError('');
    setResult(null);
    if (!selectedFile) return;
    if (!selectedFile.name.toLowerCase().endsWith('.json')) {
      setError('Please select a JSON maDMP file.');
      setMadmpFile(null);
      setSavedMadmpName(null);
      return;
    }
    setMadmpFile(selectedFile);
    setSavedMadmpName(selectedFile.name);
  }

  function handleResetDraft() {
    setFile(null);
    setMadmpFile(null);
    setSavedFileMeta(null);
    setSavedMadmpName(null);
    setResult(null);
    setEditableSchema(null);
    setError('');
  }

  // Send the CSV (and optional base maDMP) to Spring Boot's /api/schema/suggest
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
    formData.append('file', file);
    if (madmpFile) {
      formData.append('madmp', madmpFile);
    }

    try {
      setLoading(true);
      const response = await fetch('/api/schema/suggest', {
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
      if (data.payloadSchema) {
        // Clone the schema so the user can toggle required fields / types interactively
        setEditableSchema(JSON.parse(JSON.stringify(data.payloadSchema)));
      }

      // Record this operation in Dashboard recent activity
      addDataset({
        filename: file.name,
        uploadedAt: new Date().toISOString(),
        analysisType: 'ai',
        status: 'completed',
        totalIssues: null,
        totalOccurrences: null,
        qualityScore: null,
        schemaSource: data.source || 'AI Schema',
        analysisResult: null,
      });
    } catch (err) {
      setError(
        err.message || 'Something went wrong while generating the schema.',
      );
    } finally {
      setLoading(false);
    }
  }

  // Build an updated maDMP JSON object that includes the user's edits from the table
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
    const baseName = (file?.name || savedFileMeta?.name || 'suggested').replace('.csv', '');
    link.download = `${baseName}-madmp.json`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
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

  // Opens the raw JSON editor populated with the latest merged maDMP document
  function handleStartEditJson() {
    const current = buildUpdatedMadmp();
    setJsonDraft(JSON.stringify(current, null, 2));
    setJsonError('');
    setIsEditingJson(true);
  }

  // Validates JSON syntax live on every keystroke so invalid JSON cannot be applied
  function handleJsonDraftChange(nextText) {
    setJsonDraft(nextText);
    try {
      JSON.parse(nextText);
      setJsonError('');
    } catch (err) {
      setJsonError(err.message || 'Invalid JSON syntax');
    }
  }

  // Applies valid JSON edits back into result.madmp and syncs the table above
  function handleApplyJsonEdits() {
    try {
      const parsed = JSON.parse(jsonDraft);
      const nextPayloadSchema =
        parsed?.dmp?.dataset?.[0]?.distribution?.[0]?.payload_schema ||
        parsed?.dmp?.dataset?.[0]?.payload_schema ||
        parsed?.payload_schema ||
        null;

      setResult((prev) => (prev ? { ...prev, madmp: parsed } : prev));
      if (nextPayloadSchema && typeof nextPayloadSchema === 'object') {
        setEditableSchema(nextPayloadSchema);
      }
      setJsonError('');
      setIsEditingJson(false);
    } catch (err) {
      setJsonError(err.message || 'Invalid JSON syntax');
    }
  }

  return (
    <main className="upload-page">
      <header className="page-header">
        <div className="header-icon">maDMP</div>
        <div>
          <span className="eyebrow">[ raise_suite · madmp_schema_builder ]</span>
          <h1>maDMP Schema Generator</h1>
          <p>
            Infer validation rules from your CSV, customize required fields and
            types, then download the maDMP JSON for the AI Agent.
          </p>
        </div>
      </header>

      <form className="upload-form" onSubmit={handleSubmit}>
        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 01</span>
              <h2>Dataset CSV file</h2>
              <p>Drag & drop or browse your CSV dataset.</p>
            </div>
          </div>

          <label
            className={`dropzone ${dragging ? 'dragging' : ''} ${file || savedFileMeta ? 'has-file' : ''}`}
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
            <div className="dropzone-icon">{file || savedFileMeta ? '✓' : '↑'}</div>
            {file ? (
              <>
                <strong>{file.name}</strong>
                <span>
                  {(file.size / 1024).toFixed(1)} KB • Ready for schema inference
                </span>
                <span className="change-file">Replace CSV file</span>
              </>
            ) : savedFileMeta ? (
              <>
                <strong>{savedFileMeta.name}</strong>
                <span>
                  {(savedFileMeta.size / 1024).toFixed(1)} KB • Restored from previous session
                </span>
                <span className="change-file">Click to upload a new CSV</span>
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

        <section className="upload-card">
          <div className="card-heading">
            <div>
              <span className="section-kicker">STEP 02</span>
              <h2>Base maDMP JSON (Optional)</h2>
              <p>
                Attach an existing maDMP JSON if you want the generated schema
                merged into it.
              </p>
            </div>
          </div>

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
            {(madmpFile || savedMadmpName) && (
              <div className="selected-file">
                <span className="selected-file-icon">JSON</span>
                <div>
                  <strong>{madmpFile?.name || savedMadmpName}</strong>
                  <span>Base maDMP attached</span>
                </div>
                <button
                  type="button"
                  className="remove-file-btn"
                  onClick={() => {
                    setMadmpFile(null);
                    setSavedMadmpName(null);
                  }}
                  title="Remove file"
                >
                  ✕
                </button>
              </div>
            )}
          </div>
        </section>

        {error && (
          <div className="message error-message" role="alert">
            <strong>Action could not be completed</strong>
            <p>{error}</p>
          </div>
        )}

        <div className="form-actions">
          {(savedFileMeta || result) && (
            <button
              type="button"
              className="secondary-button"
              onClick={handleResetDraft}
            >
              Clear Draft
            </button>
          )}
          <button className="primary-button" type="submit" disabled={loading}>
            {loading ? (
              <>
                <span className="spinner" />
                Inferring Schema...
              </>
            ) : (
              <>
                Generate maDMP Schema
                <span>→</span>
              </>
            )}
          </button>
        </div>
      </form>

      {result && (
        <section className="results-section">
          <div className="results-header">
            <div>
              <span className="eyebrow">INTERACTIVE maDMP BUILDER</span>
              <h2>Generated Payload Schema</h2>
              <p>
                Review and fine-tune field types or required constraints before
                downloading.
              </p>
            </div>
            <div className="header-action-group">
              <button
                type="button"
                className="secondary-button"
                onClick={() => navigate('/agent')}
              >
                Open AI Agent →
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
                    if (prop.pattern) constraints.push('pattern');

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
                <p>
                  {isEditingJson
                    ? 'Edit any maDMP metadata or schema rule directly. Changes sync with the table above.'
                    : 'Reflects your interactive edits above. Switch to Edit JSON to modify any field directly.'}
                </p>
              </div>
              <div className="json-toolbar-actions">
                {isEditingJson ? (
                  <>
                    <span
                      className={`json-status-badge ${
                        jsonError ? 'json-status-badge--error' : 'json-status-badge--ok'
                      }`}
                    >
                      {jsonError ? '✗ Invalid JSON' : '✓ Valid JSON'}
                    </span>
                    <button
                      type="button"
                      className="chip-btn"
                      onClick={() => {
                        setIsEditingJson(false);
                        setJsonError('');
                      }}
                    >
                      Cancel
                    </button>
                    <button
                      type="button"
                      className="chip-btn chip-btn--apply"
                      disabled={Boolean(jsonError)}
                      onClick={handleApplyJsonEdits}
                    >
                      Apply Changes
                    </button>
                  </>
                ) : (
                  <>
                    <button
                      type="button"
                      className="chip-btn"
                      onClick={handleStartEditJson}
                    >
                      Edit JSON
                    </button>
                    <button
                      type="button"
                      className="chip-btn"
                      onClick={() => handleCopyJson(buildUpdatedMadmp())}
                    >
                      {copiedJson ? '✓ Copied' : 'Copy JSON'}
                    </button>
                  </>
                )}
              </div>
            </div>

            {isEditingJson ? (
              <div className="json-editor-wrap">
                {jsonError && (
                  <div className="json-error-banner" role="alert">
                    Syntax error: {jsonError}
                  </div>
                )}
                <textarea
                  className={`json-editor-textarea ${jsonError ? 'has-error' : ''}`}
                  value={jsonDraft}
                  onChange={(e) => handleJsonDraftChange(e.target.value)}
                  spellCheck={false}
                  aria-label="Editable maDMP JSON"
                />
              </div>
            ) : (
              <pre>{JSON.stringify(buildUpdatedMadmp(), null, 2)}</pre>
            )}
          </div>
        </section>
      )}
    </main>
  );
}
