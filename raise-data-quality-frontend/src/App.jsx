import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import MainLayout from './components/layout/MainLayout';
import Dashboard from './pages/Dashboard';
import { DatasetProvider } from './context/DatasetContext';
import { ThemeProvider } from './context/ThemeContext';
import Datasets from './pages/Datasets';
import DatasetUpload from './pages/DatasetUpload';
import QualityAnalysis from './pages/QualityAnalysis';
import Reports from './pages/Reports';
import AiAgent from './pages/AiAgent';

function App() {
  return (
    <ThemeProvider>
      <BrowserRouter>
        <DatasetProvider>
          <Routes>
            <Route element={<MainLayout />}>
              <Route path="/" element={<Dashboard />} />
              <Route path="/datasets" element={<Datasets />} />
              <Route path="/datasets/upload" element={<DatasetUpload />} />
              <Route path="/quality" element={<QualityAnalysis />} />
              <Route path="/agent" element={<AiAgent />} />
              <Route path="/reports" element={<Reports />} />
              <Route path="*" element={<Navigate to="/" replace />} />
            </Route>
          </Routes>
        </DatasetProvider>
      </BrowserRouter>
    </ThemeProvider>
  );
}

export default App;
