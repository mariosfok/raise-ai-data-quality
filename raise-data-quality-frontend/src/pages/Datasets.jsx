import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useDatasets } from '../context/DatasetContext';
import '../styles/Dataset.css';

function formatDate(dateString) {
  if (!dateString) return 'Unknown date';

  const date = new Date(dateString);

  if (Number.isNaN(date.getTime())) {
    return 'Unknown date';
  }

  return date.toLocaleString('en-GB', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function getAnalysisLabel(type) {
  if (type === 'madmp') return 'maDMP Analysis';
  if (type === 'ai') return 'AI Schema Suggestion';
  if (type === 'pid') return 'PID Discovery';

  return type || 'Unknown';
}

export default function Datasets() {
  const navigate = useNavigate();

  const { datasets, removeDataset, clearDatasets } = useDatasets();

  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState('all');

  const filteredDatasets = useMemo(() => {
    return datasets.filter((dataset) => {
      const matchesSearch = dataset.filename
        ?.toLowerCase()
        .includes(search.toLowerCase());

      const matchesFilter = filter === 'all' || dataset.analysisType === filter;

      return matchesSearch && matchesFilter;
    });
  }, [datasets, search, filter]);

  function handleClearHistory() {
    if (datasets.length === 0) return;

    const confirmed = window.confirm(
      'Are you sure you want to delete all dataset history?',
    );

    if (confirmed) {
      clearDatasets();
    }
  }

  function handleRemoveDataset(id) {
    const confirmed = window.confirm(
      'Are you sure you want to remove this dataset from history?',
    );

    if (confirmed) {
      removeDataset(id);
    }
  }

  return (
    <div className="dashboard datasets-page">
      <header className="page-header">
        <div>
          <span className="eyebrow">DATA MANAGEMENT</span>
          <h1>Datasets</h1>
          <p>Manage and explore your research datasets.</p>
        </div>

        <button
          className="primary-button"
          onClick={() => navigate('/datasets/upload')}
        >
          + Upload Dataset
        </button>
      </header>

      <section className="dataset-stats">
        <div className="dataset-stat-card">
          <span>Total datasets</span>
          <strong>{datasets.length}</strong>
        </div>

        <div className="dataset-stat-card">
          <span>Completed analyses</span>
          <strong>
            {datasets.filter((item) => item.status === 'completed').length}
          </strong>
        </div>

        <div className="dataset-stat-card">
          <span>Total quality issues</span>
          <strong>
            {datasets.reduce(
              (total, item) => total + (item.totalIssues ?? 0),
              0,
            )}
          </strong>
        </div>
      </section>

      <section className="activity-card datasets-card">
        <div className="section-heading">
          <div>
            <h2>Dataset History</h2>
            <p>View your uploaded datasets and their analysis results.</p>
          </div>

          {datasets.length > 0 && (
            <button
              className="clear-history-button"
              onClick={handleClearHistory}
            >
              Clear history
            </button>
          )}
        </div>

        {datasets.length > 0 && (
          <div className="dataset-toolbar">
            <input
              type="search"
              className="dataset-search"
              placeholder="Search by filename..."
              value={search}
              onChange={(event) => setSearch(event.target.value)}
            />

            <select
              className="dataset-filter"
              value={filter}
              onChange={(event) => setFilter(event.target.value)}
            >
              <option value="all">All analysis types</option>
              <option value="madmp">maDMP Analysis</option>
              <option value="ai">AI Schema Suggestion</option>
              <option value="pid">PID Discovery</option>
            </select>
          </div>
        )}

        {datasets.length === 0 ? (
          <div className="empty-state">
            <div className="empty-icon">▤</div>
            <h3>No datasets found</h3>
            <p>You haven't uploaded any datasets yet.</p>
          </div>
        ) : filteredDatasets.length === 0 ? (
          <div className="empty-state">
            <h3>No matching datasets</h3>
            <p>Try changing your search or filter.</p>
          </div>
        ) : (
          <div className="dataset-table-wrapper">
            <table className="dataset-table">
              <thead>
                <tr>
                  <th>Dataset</th>
                  <th>Analysis type</th>
                  <th>Uploaded</th>
                  <th>Status</th>
                  <th>Quality issues</th>
                  <th>Schema source</th>
                  <th></th>
                </tr>
              </thead>

              <tbody>
                {filteredDatasets.map((dataset) => (
                  <tr key={dataset.id}>
                    <td>
                      <strong className="dataset-filename">
                        {dataset.filename}
                      </strong>
                    </td>

                    <td>{getAnalysisLabel(dataset.analysisType)}</td>

                    <td>{formatDate(dataset.uploadedAt)}</td>

                    <td>
                      <span
                        className={`dataset-status ${
                          dataset.status === 'completed'
                            ? 'status-completed'
                            : 'status-failed'
                        }`}
                      >
                        {dataset.status || 'Unknown'}
                      </span>
                    </td>

                    <td>
                      {dataset.totalIssues == null ? '—' : dataset.totalIssues}
                    </td>

                    <td>{dataset.schemaSource || '—'}</td>

                    <td>
                      <button
                        className="dataset-delete-button"
                        title="Remove from history"
                        onClick={() => handleRemoveDataset(dataset.id)}
                      >
                        Delete
                      </button>
                    </td>
                    {dataset.analysisResult && (
                      <button
                        className="text-button"
                        style={{ marginRight: '12px' }}
                        onClick={() => navigate(`/quality?id=${dataset.id}`)}
                      >
                        Inspect
                      </button>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {datasets.length > 0 && (
          <p className="dataset-count">
            Showing {filteredDatasets.length} of {datasets.length} datasets
          </p>
        )}
      </section>
    </div>
  );
}
