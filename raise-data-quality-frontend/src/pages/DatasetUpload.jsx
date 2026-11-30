import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/DatasetUpload.css';

export default function DatasetUpload() {
  const navigate = useNavigate();
  const { addDataset } = useDatasets();

  // Uploaded CSV file and optional existing maDMP template
  const [file, setFile] = useState(null);
  const [madmpFile, setMadmpFile] = useState(null);
  const [dragging, setDragging] = useState(false);

  // Request status and generated schema state
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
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
    link.download = `${file?.name.replace('.csv', '') || 'suggested'}-madmp.json`;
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

  return (
    <main className="upload-page">
      <header className="page-header">
        <div className="header-icon">maDMP</div>
        <div>
          <span className="eyebrow">RAISE SUITE • SCHEMA BUILDER</span>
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
                  {(file.size / 1024).toFixed(1)} KB • Ready for schema inference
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
            {madmpFile && (
              <div className="selected-file">
                <span className="selected-file-icon">JSON</span>
                <div>
                  <strong>{madmpFile.name}</strong>
                  <span>Base maDMP attached</span>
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
        </section>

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
