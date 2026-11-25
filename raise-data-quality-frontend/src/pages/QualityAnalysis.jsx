import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/DatasetUpload.css';

const DIMENSIONS = [
  'completeness',
  'validity',
  'uniqueness',
  'consistency',
  'plausibility',
];

export default function QualityAnalysis() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { datasets } = useDatasets();

  const analyzedDatasets = datasets.filter((d) => d.analysisResult);
  const initialId = searchParams.get('id') || analyzedDatasets[0]?.id || '';
  const [selectedId, setSelectedId] = useState(initialId);

  const selectedDataset =
    analyzedDatasets.find((d) => d.id === selectedId) || analyzedDatasets[0];
  const report = selectedDataset?.analysisResult;

  if (analyzedDatasets.length === 0) {
    return (
      <div className="dashboard">
        <header className="page-header">
          <div>
            <span className="eyebrow">DATA QUALITY</span>
            <h1>Quality Analysis</h1>
            <p>Explore data quality findings and dimension breakdowns.</p>
          </div>
        </header>
        <section className="activity-card">
          <div className="empty-state">
            <div className="empty-icon">✓</div>
            <h3>No analyses performed yet</h3>
            <p>Upload a CSV dataset to run your first quality evaluation.</p>
            <button
              className="primary-button"
              style={{ marginTop: '18px' }}
              onClick={() => navigate('/datasets/upload')}
            >
              + Analyze Dataset
            </button>
          </div>
        </section>
      </div>
    );
  }

  const maxCount = Math.max(
    1,
    ...DIMENSIONS.map((dim) => (report?.findings?.[dim] || []).length),
  );

  return (
    <div className="dashboard">
      <header className="page-header">
        <div>
          <span className="eyebrow">INTERACTIVE EXPLORER</span>
          <h1>Quality Analysis</h1>
          <p>Inspect dimension distributions and detailed quality defects.</p>
        </div>
        <select
          className="dataset-filter"
          value={selectedDataset?.id || ''}
          onChange={(e) => setSelectedId(e.target.value)}
        >
          {analyzedDatasets.map((d) => (
            <option key={d.id} value={d.id}>
              {d.filename} ({d.totalIssues ?? 0} issues)
            </option>
          ))}
        </select>
      </header>

      <section className="stats-grid">
        <div className="stat-card">
          <span>Health Score</span>
          <strong>{selectedDataset?.qualityScore ?? 100}%</strong>
          <small>Overall quality index</small>
        </div>
        <div className="stat-card">
          <span>Distinct Issues</span>
          <strong>{report?.totalIssues ?? 0}</strong>
          <small>Across 5 dimensions</small>
        </div>
        <div className="stat-card">
          <span>Total Occurrences</span>
          <strong>{report?.totalOccurrences ?? 0}</strong>
          <small>Affected records</small>
        </div>
        <div className="stat-card">
          <span>Schema Source</span>
          <strong style={{ fontSize: '20px' }}>
            {selectedDataset?.schemaSource || 'AI'}
          </strong>
          <small>Validation reference</small>
        </div>
      </section>

      <section className="activity-card" style={{ marginBottom: '24px' }}>
        <div className="section-heading">
          <div>
            <h2>Issues by Quality Dimension</h2>
            <p>Distribution of detected defects across the 5 core dimensions</p>
          </div>
        </div>

        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            gap: '14px',
            marginTop: '20px',
          }}
        >
          {DIMENSIONS.map((dim) => {
            const count = (report?.findings?.[dim] || []).length;
            const widthPct = Math.round((count / maxCount) * 100);
            return (
              <div
                key={dim}
                style={{
                  display: 'grid',
                  gridTemplateColumns: '140px 1fr 50px',
                  alignItems: 'center',
                  gap: '14px',
                }}
              >
                <strong
                  style={{ textTransform: 'capitalize', fontSize: '13px' }}
                >
                  {dim}
                </strong>
                <div
                  style={{
                    height: '12px',
                    background: '#eef2f8',
                    borderRadius: '8px',
                    overflow: 'hidden',
                  }}
                >
                  <div
                    style={{
                      width: `${widthPct}%`,
                      height: '100%',
                      background:
                        count > 0
                          ? 'linear-gradient(90deg, #4361d8, #7459c4)'
                          : 'transparent',
                      borderRadius: '8px',
                      transition: 'width 0.5s ease',
                    }}
                  />
                </div>
                <span
                  style={{
                    fontWeight: 700,
                    fontSize: '13px',
                    textAlign: 'right',
                  }}
                >
                  {count}
                </span>
              </div>
            );
          })}
        </div>
      </section>

      <section className="activity-card">
        <div className="section-heading">
          <div>
            <h2>All Detected Findings</h2>
            <p>Detailed breakdown for {selectedDataset?.filename}</p>
          </div>
          <button className="text-button" onClick={() => navigate('/reports')}>
            Go to Export →
          </button>
        </div>

        <div style={{ marginTop: '16px' }}>
          {DIMENSIONS.flatMap((dim) =>
            (report?.findings?.[dim] || []).map((item, idx) => (
              <div
                key={`${dim}-${idx}`}
                style={{
                  padding: '16px 0',
                  borderBottom: '1px solid #edf0f5',
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    gap: '12px',
                  }}
                >
                  <strong>
                    [{dim.toUpperCase()}] {item.issue}
                  </strong>
                  <div style={{ display: 'flex', gap: '8px' }}>
                    <span className={`severity-tag severity-${item.severity}`}>
                      {item.severity}
                    </span>
                    <span
                      className={`source-tag ${item.checkType === 'ai' ? 'ai' : 'java'}`}
                    >
                      {item.checkType === 'ai' ? 'AI' : 'Deterministic'}
                    </span>
                  </div>
                </div>
                <p
                  style={{
                    color: '#4b5a70',
                    fontSize: '13px',
                    margin: '8px 0',
                  }}
                >
                  {item.explanation}
                </p>
                <small style={{ color: '#7a879a' }}>
                  Column: <strong>{item.column || 'Dataset'}</strong> •
                  Occurrences: <strong>{item.occurrences}</strong> • Batches:{' '}
                  <strong>{(item.batches || []).join(', ') || 'All'}</strong>
                </small>
              </div>
            )),
          )}
        </div>
      </section>
    </div>
  );
}
