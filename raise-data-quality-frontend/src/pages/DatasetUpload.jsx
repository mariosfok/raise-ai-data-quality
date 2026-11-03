import { useState } from 'react';
import './DatasetUpload.css';

export default function DatasetUpload() {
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

    if (uploadMode === 'pid') {
      if (!pid.trim()) {
        setError('Please enter your RAISE PID.');
        return;
      }
    }

    const formData = new FormData();
    formData.append('dataset', file);
    formData.append('madmp', madmpFile);

    let endpoint;

    if (uploadMode === 'madmp') {
      endpoint = '/api/ai/analyze';
    } else if (uploadMode === 'ai') {
      endpoint = '/api/schema/suggest';
    } else if (uploadMode === 'pid') {
      endpoint = '/api/metadata/find';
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
          data.message || `Request failed with status ${response.status}`,
        );
      }

      setResult(data);
    } catch (err) {
      setError(
        err.message || 'Something went wrong while analyzing the dataset.',
      );
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="upload-page">
      <header className="page-header">
        <div>
          <span className="eyebrow">DATA MANAGEMENT</span>
          <h1>Upload Dataset</h1>
          <p>
            Upload a CSV dataset and provide its RAISE identifier to discover
            relevant metadata.
          </p>
        </div>
      </header>

      <form className="upload-form" onSubmit={handleSubmit}>
        <section className="upload-card">
          <div className="card-heading">
            <div>
              <h2>Metadata source</h2>
              <p>Choose how you want to provide metadata for your dataset.</p>
            </div>
            <span className="step-number">01</span>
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
                onChange={(event) => setUploadMode(event.target.value)}
              />
              <strong>Upload with maDMP</strong>
              <span>Provide your dataset and an existing maDMP file.</span>
            </label>

            <label
              className={`mode-option ${uploadMode === 'ai' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="ai"
                checked={uploadMode === 'ai'}
                onChange={(event) => setUploadMode(event.target.value)}
              />
              <strong>AI schema suggestion</strong>
              <span>Let AI suggest metadata and validation rules.</span>
            </label>

            <label
              className={`mode-option ${uploadMode === 'pid' ? 'active' : ''}`}
            >
              <input
                type="radio"
                name="uploadMode"
                value="pid"
                checked={uploadMode === 'pid'}
                onChange={(event) => setUploadMode(event.target.value)}
              />
              <strong>Find existing maDMP</strong>
              <span>Search for metadata using your RAISE PID.</span>
            </label>
          </div>
        </section>
        <section className="upload-card">
          <div className="card-heading">
            <div>
              <h2>Dataset file</h2>
              <p>Select the CSV file you want to analyze.</p>
            </div>
            <span className="step-number"></span>
          </div>

          <label
            className={`dropzone ${dragging ? 'dragging' : ''}`}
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

            <div className="upload-icon">↑</div>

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
                <h2>maDMP file</h2>
                <p>Upload your existing maDMP JSON document.</p>
              </div>
              <span className="step-number">01</span>
            </div>

            <label className="field-label" htmlFor="madmp-file">
              maDMP JSON
            </label>

            <input
              id="madmp-file"
              className="madmp-file-input"
              type="file"
              accept=".json,application/json"
              onChange={(event) => handleMadmpFile(event.target.files[0])}
            />

            {madmpFile && (
              <p className="field-hint">Selected file: {madmpFile.name}</p>
            )}
          </section>
        )}

        {uploadMode === 'ai' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <h2>AI schema suggestion</h2>
                <p>No metadata file is required.</p>
              </div>
              <span className="step-number">02</span>
            </div>

            <p>
              The AI assistant will analyze your dataset and suggest metadata
              and validation rules for your review.
            </p>
          </section>
        )}

        {uploadMode === 'pid' && (
          <section className="upload-card">
            <div className="card-heading">
              <div>
                <h2>Dataset identification</h2>
                <p>Find existing metadata using your RAISE identifier.</p>
              </div>
              <span className="step-number">03</span>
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

            <p className="field-hint">
              The identifier will be used to search for related metadata
              records.
            </p>
          </section>
        )}
        {error && (
          <div className="message error-message" role="alert">
            <strong>Something went wrong</strong>
            <p>{error}</p>
          </div>
        )}

        <div className="form-actions">
          <button className="primary-button" type="submit" disabled={loading}>
            {loading ? (
              <>
                <span className="spinner" />
                Discovering metadata...
              </>
            ) : (
              'Analyze Dataset →'
            )}
          </button>
        </div>
      </form>

      {result && (
        <section className="result-card">
          <div className="result-heading">
            <div>
              <span className="eyebrow">DISCOVERY RESULTS</span>
              <h2>Metadata discovery</h2>
            </div>
            <span className="result-status">
              {result.source || 'completed'}
            </span>
          </div>

          <div className="result-grid">
            <div>
              <span>Source</span>
              <strong>{result.source || 'None'}</strong>
            </div>
            <div>
              <span>Metadata found</span>
              <strong>{result.madmp ? 'Yes' : 'No'}</strong>
            </div>
            <div>
              <span>Confirmation required</span>
              <strong>{result.requiresConfirmation ? 'Yes' : 'No'}</strong>
            </div>
          </div>

          {result.payloadSchema && (
            <div className="schema-preview">
              <h3>Payload schema</h3>
              <pre>{JSON.stringify(result.payloadSchema, null, 2)}</pre>
            </div>
          )}

          {result.warnings?.length > 0 && (
            <div className="warnings">
              <h3>Warnings</h3>
              <ul>
                {result.warnings.map((warning, index) => (
                  <li key={index}>{warning}</li>
                ))}
              </ul>
            </div>
          )}
        </section>
      )}
    </div>
  );
}
