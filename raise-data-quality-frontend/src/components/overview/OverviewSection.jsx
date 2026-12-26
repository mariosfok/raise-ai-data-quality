import useReveal from '../../hooks/useReveal';

// Wrapper for every narrative section: centered header on top, full-width content below.
// `tone="subtle"` gives the section a slightly different background band.
export default function OverviewSection({ id, index, kicker, title, lead, tone, children }) {
  // useReveal returns a ref to attach and a flag that becomes true when the section scrolls into view
  const { ref, isVisible } = useReveal(0.08);

  return (
    <section id={id} className={`ov-section ${tone === 'subtle' ? 'ov-section--subtle' : ''}`}>
      <div ref={ref} className={`ov-section-inner ov-reveal ${isVisible ? 'is-visible' : ''}`}>
        <header className="ov-section-head">
          <span className="ov-kicker">
            <span className="ov-index">{index}</span> {kicker}
          </span>
          <h2>{title}</h2>
          {lead && <p className="ov-lead">{lead}</p>}
        </header>
        {children}
      </div>
    </section>
  );
}
