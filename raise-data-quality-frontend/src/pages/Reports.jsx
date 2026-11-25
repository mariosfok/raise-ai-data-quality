import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';

export default function Reports() {
  const navigate = useNavigate();
  const { datasets } = useDatasets();
  const analyzed = datasets.filter((d) => d.analysisResult);
  const [selectedId, setSelectedId] = useState(analyzed[0]?.id || '');

  const current = analyzed.find((d) => d.id === selectedId) || analyzed[0];

  function exportJson() {
    if (!current?.analysisResult) return;
    const blob = new Blob([JSON.stringify(current.analysisResult, null, 2)], {
      type: 'application/json',
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${current.filename.replace('.csv', '')}-dq-report.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  function exportCsv() {
    if (!current?.analysisResult?.findings) return;
    const rows = [
      [
        'Dimension',
        'Column',
        'Issue',
        'Severity',
        'CheckType',
        'Occurrences',
        'Batches',
        'Recommendation',
      ],
    ];

    Object.entries(current.analysisResult.findings).forEach(([dim, items]) => {
      (items || []).forEach((item) => {
        rows.push([
          dim,
          item.column || 'Dataset',
          `"${(item.issue || '').replaceAll('"', '""')}"`,
          item.severity || '',
          item.checkType || '',
          item.occurrences ?? 1,
          `"${(item.batches || []).join(',')}"`,
          `"${(item.recommendation || '').replaceAll('"', '""')}"`,
        ]);
      });
    });

    const csvContent = rows.map((r) => r.join(',')).join('\n');
    const blob = new Blob([csvContent], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${current.filename.replace('.csv', '')}-issues.csv`;
    a.click();
    URL.revokeObjectURL(url);
  }

  return (
    <div className="dashboard">
      <header className="page-header">
        <div>
          <span className="eyebrow">REPORTING & EXPORT</span>
          <h1>Reports</h1>
          <p>Download structured data quality reports in JSON or CSV format.</p>
        </div>
      </header>

      {analyzed.length === 0 ? (
        <section className="activity-card">
          <div className="empty-state">
            <div className="empty-icon">☰</div>
            <h3>No reports available</h3>
            <p>
              Analyze a dataset first to generate downloadable quality reports.
            </p>
            <button
              className="primary-button"
              style={{ marginTop: '18px' }}
              onClick={() => navigate('/datasets/upload')}
            >
              + Upload Dataset
            </button>
          </div>
        </section>
      ) : (
        <section className="activity-card">
          <div className="section-heading">
            <div>
              <h2>Export Quality Report</h2>
              <p>Select an analyzed dataset to export its findings</p>
            </div>
            <select
              className="dataset-filter"
              value={current?.id || ''}
              onChange={(e) => setSelectedId(e.target.value)}
            >
              {analyzed.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.filename} — Score: {d.qualityScore ?? 100}%
                </option>
              ))}
            </select>
          </div>

          <div
            style={{
              display: 'flex',
              gap: '14px',
              marginTop: '24px',
              flexWrap: 'wrap',
            }}
          >
            <button className="primary-button" onClick={exportCsv}>
              ↓ Download Issues CSV
            </button>
            <button className="primary-button" onClick={exportJson}>
              ↓ Download Full JSON Report
            </button>
          </div>

          <pre
            style={{
              marginTop: '24px',
              padding: '20px',
              background: '#151f31',
              color: '#d6e0f0',
              borderRadius: '12px',
              fontSize: '12px',
              maxHeight: '420px',
              overflow: 'auto',
            }}
          >
            {JSON.stringify(current?.analysisResult, null, 2)}
          </pre>
        </section>
      )}
    </div>
  );
}
