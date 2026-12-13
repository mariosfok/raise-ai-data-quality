import { useEffect } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import Sidebar from './Sidebar';

export default function MainLayout() {
  const { pathname } = useLocation();
  const isLanding = pathname === '/';

  // Always start at the top of the page when navigating between routes
  useEffect(() => {
    window.scrollTo({ top: 0, left: 0, behavior: 'instant' });
  }, [pathname]);

  return (
    <div className="app-layout">
      <Sidebar />

      <main className={isLanding ? 'main-content main-content--landing' : 'main-content'}>
        <Outlet />
      </main>
    </div>
  );
}
