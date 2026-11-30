import { NavLink } from 'react-router-dom';
import { useTheme } from '../../context/ThemeContext';

const navigation = [
  { name: 'Dashboard', path: '/', icon: '⌂', end: true },
  { name: 'Schema Generator', path: '/datasets/upload', icon: '↑', end: true },
  { name: 'AI Agent', path: '/agent', icon: '✦' },
];

export default function Sidebar() {
  const { theme, toggleTheme } = useTheme();

  return (
    <aside className="sidebar">
      <div className="sidebar-brand">
        <div className="brand-icon">R</div>
        <div>
          <h2>RAISE</h2>
          <span>Data Quality Assistant</span>
        </div>
      </div>

      <div className="sidebar-section-label">WORKSPACE</div>
      <nav className="sidebar-nav">
        {navigation.map((item) => (
          <NavLink
            key={item.path}
            to={item.path}
            end={item.end}
            className={({ isActive }) => `nav-item ${isActive ? 'active' : ''}`}
          >
            <span className="nav-icon">{item.icon}</span>
            <span className="nav-label">{item.name}</span>
          </NavLink>
        ))}
      </nav>

      <div className="sidebar-bottom">
        <button
          type="button"
          className="theme-toggle-btn"
          onClick={toggleTheme}
          title="Switch color theme"
        >
          <span className="nav-icon">{theme === 'dark' ? '☀' : '☾'}</span>
          <span className="nav-label">
            {theme === 'dark' ? 'Light Mode' : 'Dark Mode'}
          </span>
        </button>

        <div className="sidebar-footer">
          <div className="user-avatar">U</div>
          <div>
            <strong>Researcher</strong>
            <span>Workspace</span>
          </div>
        </div>
      </div>
    </aside>
  );
}
