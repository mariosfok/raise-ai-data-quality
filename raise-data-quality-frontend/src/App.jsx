import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import MainLayout from './components/layout/MainLayout';
import Dashboard from './pages/Dashboard';
import { DatasetProvider } from './context/DatasetContext';
import { ThemeProvider } from './context/ThemeContext';
import { AgentSessionProvider } from './context/AgentSessionContext';
import DatasetUpload from './pages/DatasetUpload';
import AiAgent from './pages/AiAgent';
import AgentChat from './pages/AgentChat';

function App() {
  return (
    <ThemeProvider>
      <BrowserRouter>
        <DatasetProvider>
          <AgentSessionProvider>
            <Routes>
              <Route element={<MainLayout />}>
                <Route path="/" element={<Dashboard />} />
                <Route path="/agent" element={<AiAgent />} />
                <Route path="/agent/chat" element={<AgentChat />} />
                <Route path="/datasets/upload" element={<DatasetUpload />} />
                <Route path="*" element={<Navigate to="/" replace />} />
              </Route>
            </Routes>
          </AgentSessionProvider>
        </DatasetProvider>
      </BrowserRouter>
    </ThemeProvider>
  );
}

export default App;
