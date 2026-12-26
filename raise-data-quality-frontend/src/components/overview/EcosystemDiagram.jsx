// Diagram: RAISE Suite is the broad ecosystem; our application is ONE complementary piece inside it.
export default function EcosystemDiagram() {
  return (
    <div className="ov-panel ov-eco" role="img" aria-label="RAISE Suite ecosystem with RAISE AI Data Quality as one complementary component">
      <div className="ov-eco-outer">
        <span className="ov-mono ov-eco-label">European research infrastructure · Horizon Europe · EOSC</span>

        <div className="ov-eco-suite">
          <span className="ov-mono ov-eco-label">RAISE Suite · FAIR-by-Design</span>

          <div className="ov-eco-grid">
            <div className="ov-eco-cell">Processing-ready datasets</div>
            <div className="ov-eco-cell">Interoperable workflows</div>
            <div className="ov-eco-cell">maDMP metadata</div>
            <div className="ov-eco-cell">Computational reuse</div>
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
