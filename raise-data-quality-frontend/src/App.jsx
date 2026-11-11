import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';

import MainLayout from './components/layout/MainLayout';

import Dashboard from './pages/Dashboard';
import { DatasetProvider } from './context/DatasetContext';
import Datasets from './pages/Datasets';
import DatasetUpload from './pages/DatasetUpload';
import MetadataDiscovery from './pages/MetadataDiscovery';
import QualityAnalysis from './pages/QualityAnalysis';
import Reports from './pages/Reports';

function App() {
  return (
    <BrowserRouter>
      <DatasetProvider>
        <Routes>
          <Route element={<MainLayout />}>
            <Route path="/" element={<Dashboard />} />

            <Route path="/datasets" element={<Datasets />} />
            <Route path="/datasets/upload" element={<DatasetUpload />} />

            <Route path="/metadata" element={<MetadataDiscovery />} />
            <Route path="/quality" element={<QualityAnalysis />} />
            <Route path="/reports" element={<Reports />} />

            <Route path="*" element={<Navigate to="/" replace />} />
          </Route>
        </Routes>
      </DatasetProvider>
    </BrowserRouter>
  );
}

export default App;
