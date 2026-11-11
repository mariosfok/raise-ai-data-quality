export default function Reports() {
  return (
    <div className="dashboard">
      <header className="page-header">
        <div>
          <span className="eyebrow">REPORTING</span>
          <h1>Reports</h1>
          <p>Review and export your data quality reports.</p>
        </div>
      </header>

      <section className="activity-card">
        <div className="empty-state">
          <div className="empty-icon">▧</div>
          <h3>No reports available</h3>
          <p>Reports will appear here after performing quality analyses.</p>
        </div>
      </section>
    </div>
  );
}
