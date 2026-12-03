import { useCallback, useEffect, useRef, useState } from 'react';
import { NavLink, Link, useLocation } from 'react-router-dom';
import { useTheme } from '../../context/ThemeContext';
import { useAgentSession } from '../../context/AgentSessionContext';

// Navigation items stored in one array so both links and the sliding indicator stay in sync
const NAV_ITEMS = [
  { to: '/', label: 'Overview', end: true },
  { to: '/agent', label: 'Quality Inspector', end: true },
  { to: '/agent/chat', label: 'AI Chat', end: false, showLiveDot: true },
  { to: '/datasets/upload', label: 'maDMP Schema', end: true },
];

export default function Sidebar() {
  const { theme, toggleTheme } = useTheme();
  const { session } = useAgentSession();
  const { pathname } = useLocation();

  // References to the <nav> container and each link DOM node for measuring position
  const navRef = useRef(null);
  const linkRefs = useRef([]);

  // Stores the sliding indicator's horizontal position, width, and visibility
  const [indicator, setIndicator] = useState({ left: 0, width: 0, visible: false });

  // Measures a specific link element and moves the indicator bar underneath it
  const moveIndicatorToElement = useCallback((el) => {
    const navEl = navRef.current;
    if (!navEl || !el) return;
    const navRect = navEl.getBoundingClientRect();
    const linkRect = el.getBoundingClientRect();
    setIndicator({
      left: linkRect.left - navRect.left,
      width: linkRect.width,
      visible: true,
    });
  }, []);

  // Finds the currently active route link and snaps the indicator back to it
  const snapToActive = useCallback(() => {
    const activeIndex = NAV_ITEMS.findIndex((item) =>
      item.end ? pathname === item.to : pathname.startsWith(item.to)
    );
    const activeEl = linkRefs.current[activeIndex];
    if (activeEl) {
      moveIndicatorToElement(activeEl);
    } else {
      setIndicator((prev) => ({ ...prev, visible: false }));
    }
  }, [pathname, moveIndicatorToElement]);

  // Re-align the indicator whenever the route changes or the window resizes
  useEffect(() => {
    snapToActive();
    window.addEventListener('resize', snapToActive);
    return () => window.removeEventListener('resize', snapToActive);
  }, [snapToActive]);

  return (
    <header className="top-nav">
      <div className="top-nav-inner">
        <Link to="/" className="nav-brand">
          {/* 3x3 Data-Cell Logo: 8 structured cells + 1 highlighted anomaly cell in coral */}
          <span className="nav-brand-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
              <rect x="2" y="2" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--brand" />
              <rect x="9.25" y="2" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--brand" />
              <rect x="16.5" y="2" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--plan" />
              <rect x="2" y="9.25" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--brand" />
              <rect x="9.25" y="9.25" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--anomaly" />
              <rect x="16.5" y="9.25" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--muted" />
              <rect x="2" y="16.5" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--brand" />
              <rect x="9.25" y="16.5" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--muted" />
              <rect x="16.5" y="16.5" width="5.5" height="5.5" rx="1.4" className="logo-cell logo-cell--verified" />
            </svg>
          </span>
          <span className="nav-brand-name">RAISE</span>
          <span className="nav-brand-sub">Suite · Data Quality</span>
        </Link>

        <nav
          ref={navRef}
          className="top-nav-links"
          aria-label="Primary navigation"
          onMouseLeave={snapToActive}
        >
          {NAV_ITEMS.map((item, idx) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              ref={(el) => {
                linkRefs.current[idx] = el;
              }}
              onMouseEnter={(e) => moveIndicatorToElement(e.currentTarget)}
              onFocus={(e) => moveIndicatorToElement(e.currentTarget)}
              className={({ isActive }) => `top-nav-link ${isActive ? 'active' : ''}`}
            >
              {item.label}
              {item.showLiveDot && session && (
                <span className="nav-live-dot" title={`Active: ${session.filename}`} />
              )}
            </NavLink>
          ))}

          {/* Sliding underline bar positioned dynamically under the hovered or active link */}
          <span
            className={`nav-indicator ${indicator.visible ? 'is-visible' : ''}`}
            aria-hidden="true"
            style={{
              transform: `translateX(${indicator.left}px)`,
              width: `${indicator.width}px`,
            }}
          />
        </nav>

        <div className="top-nav-actions">
          <button
            type="button"
            className="nav-theme-btn"
            onClick={toggleTheme}
            aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
            title={theme === 'dark' ? 'Light Mode' : 'Dark Mode'}
          >
            {theme === 'dark' ? '☀' : '☾'}
          </button>

          <Link to={session ? '/agent/chat' : '/agent'} className="nav-cta-pill">
            <span>{session ? 'Open Chat' : 'Inspect Dataset'}</span>
            <span className="nav-cta-arrow" aria-hidden="true">→</span>
          </Link>
        </div>
      </div>
    </header>
  );
}
