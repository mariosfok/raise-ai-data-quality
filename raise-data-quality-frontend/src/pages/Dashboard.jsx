import { useNavigate } from 'react-router-dom';

export default function Dashboard() {
  const navigate = useNavigate();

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
            Discover metadata, validate datasets and identify potential data
            quality issues in one place.
          </p>

          <button
            className="welcome-button"
            onClick={() => navigate('/datasets/upload')}
          >
            Get Started →
          </button>
        </div>

        <div className="welcome-symbol">✦</div>
      </section>

      <section className="stats-grid">
        <div className="stat-card">
          <span>Total Datasets</span>
          <strong>0</strong>
          <small>Datasets uploaded</small>
        </div>

        <div className="stat-card">
          <span>Metadata Discovered</span>
          <strong>0</strong>
          <small>Metadata records found</small>
        </div>

        <div className="stat-card">
          <span>Quality Analyses</span>
          <strong>0</strong>
          <small>Analyses performed</small>
        </div>

        <div className="stat-card">
          <span>Issues Detected</span>
          <strong>0</strong>
          <small>Data quality issues</small>
        </div>
      </section>

      <section className="activity-card">
        <div className="section-heading">
          <div>
            <h2>Recent Activity</h2>
            <p>Your latest dataset operations</p>
          </div>

          <button className="text-button" onClick={() => navigate('/datasets')}>
            View Datasets →
          </button>
        </div>

        <div className="empty-state">
          <div className="empty-icon">▤</div>
          <h3>No activity yet</h3>
          <p>Upload your first dataset to get started.</p>
        </div>
      </section>
    </div>
  );
}
