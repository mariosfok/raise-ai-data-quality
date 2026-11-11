import { NavLink } from 'react-router-dom';

const navigation = [
  {
    name: 'Dashboard',
    path: '/',
    icon: '⌂',
    end: true,
  },
  {
    name: 'Datasets',
    path: '/datasets',
    icon: '▤',
    end: true,
  },

  {
    name: 'Upload Dataset',
    path: '/datasets/upload',
    icon: '↑',
    end: true,
  },
  {
    name: 'Metadata Discovery',
    path: '/metadata',
    icon: '⌕',
  },
  {
    name: 'Quality Analysis',
    path: '/quality',
    icon: '◈',
  },
  {
    name: 'Reports',
    path: '/reports',
    icon: '▧',
  },
];

export default function Sidebar() {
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

      <div className="sidebar-footer">
        <div className="user-avatar">U</div>

        <div>
          <strong>Researcher</strong>
          <span>Workspace</span>
        </div>
      </div>
    </aside>
  );
}
