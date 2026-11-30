import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/Dataset.css';

export default function Dashboard() {
  const navigate = useNavigate();
  const { datasets } = useDatasets();

  const totalDatasets = datasets.length;
  const schemasGenerated = datasets.filter(
    (d) => d.analysisType === 'ai',
  ).length;
  const qualityAnalyses = datasets.filter(
    (d) => d.analysisType === 'madmp',
  ).length;
  const issuesDetected = datasets.reduce(
    (sum, d) => sum + (d.totalIssues ?? 0),
    0,
  );

  return (
    <div className="dashboard">
      <header className="page-header">
        <div>
          <span className="eyebrow">WORKSPACE OVERVIEW</span>
          <h1>Dashboard</h1>
          <p>Monitor your datasets and data quality activities.</p>
        </div>
        <button
          className="primary-button"
          onClick={() => navigate('/datasets/upload')}
        >
          + Upload Dataset
        </button>
      </header>

      <section className="welcome-card">
        <div>
          <span className="welcome-label">RAISE DATA QUALITY ASSISTANT</span>
          <h2>Better data starts with better quality.</h2>
          <p>
            Generate maDMP schemas, validate datasets and identify potential
            data quality issues using hybrid deterministic and AI checks.
          </p>
          <button
            className="welcome-button"
            onClick={() => navigate('/datasets/upload')}
          >
            Get Started
          </button>
        </div>
        <div className="welcome-symbol">✓</div>
      </section>

      <section className="stats-grid">
        <div className="stat-card">
          <span>Total Datasets</span>
          <strong>{totalDatasets}</strong>
          <small>Datasets processed</small>
        </div>
        <div className="stat-card">
          <span>maDMP Schemas</span>
          <strong>{schemasGenerated}</strong>
          <small>Schemas generated</small>
        </div>
        <div className="stat-card">
          <span>Quality Analyses</span>
          <strong>{qualityAnalyses}</strong>
          <small>Analyses performed</small>
        </div>
        <div className="stat-card">
          <span>Issues Detected</span>
          <strong>{issuesDetected}</strong>
          <small>Data quality issues</small>
        </div>
      </section>

      <section className="activity-card">
        <div className="section-heading">
          <div>
            <h2>Recent Activity</h2>
            <p>Your latest dataset operations</p>
          </div>
          <button className="text-button" onClick={() => navigate('/agent')}>
            Open AI Agent
          </button>
        </div>

        {datasets.length === 0 ? (
          <div className="empty-state">
            <div className="empty-icon">▤</div>
            <h3>No activity yet</h3>
            <p>Upload your first dataset to get started.</p>
          </div>
        ) : (
          <div className="dataset-table-wrapper" style={{ marginTop: '18px' }}>
            <table className="dataset-table">
              <thead>
                <tr>
                  <th>Dataset</th>
                  <th>Operation</th>
                  <th>Issues</th>
                  <th>Source</th>
                </tr>
              </thead>
              <tbody>
                {datasets.slice(0, 5).map((d) => (
                  <tr key={d.id}>
                    <td>
                      <strong>{d.filename}</strong>
                    </td>
                    <td>
                      {d.analysisType === 'madmp'
                        ? 'Data Quality Analysis'
                        : 'maDMP Generation'}
                    </td>
                    <td>{d.totalIssues ?? '—'}</td>
                    <td>{d.schemaSource || '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  );
}
