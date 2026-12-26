// Diagram: RAISE Suite is the broad ecosystem; our application is ONE complementary piece inside it.
export default function EcosystemDiagram() {
  return (
    <div className="ov-panel ov-eco" role="img" aria-label="RAISE Suite ecosystem with RAISE AI Data Quality as one complementary component">
      <div className="ov-eco-outer">
        <span className="ov-mono ov-eco-label">European research infrastructure · Horizon Europe · EOSC</span>

        <div className="ov-eco-suite">
          <span className="ov-mono ov-eco-label">RAISE Suite · Research Analysis Identifier System</span>

          <div className="ov-eco-grid">
            <div className="ov-eco-cell">Data open for processing</div>
            <div className="ov-eco-cell">FAIR-by-Design workflows</div>
            <div className="ov-eco-cell">maDMP &amp; persistent IDs</div>
            <div className="ov-eco-cell">EOSC &amp; GDPR-aware sharing</div>
          </div>

          <div className="ov-eco-us">
            <span className="ov-eco-pulse" aria-hidden="true" />
            <div>
              <strong>RAISE AI Data Quality</strong>
              <span>Complementary assessment and governance tool: inspects, validates and explains dataset quality.</span>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
