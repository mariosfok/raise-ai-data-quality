import { Outlet, useLocation } from 'react-router-dom';
import Sidebar from './Sidebar';

export default function MainLayout() {
  const { pathname } = useLocation();
  const isLanding = pathname === '/';

  return (
    <div className="app-layout">
      <Sidebar />

      <main className={isLanding ? 'main-content main-content--landing' : 'main-content'}>
        <Outlet />
      </main>
    </div>
  );
}
