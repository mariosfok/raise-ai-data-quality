import { createContext, useContext, useEffect, useState } from 'react';

const DatasetContext = createContext(null);

const STORAGE_KEY = 'raise-datasets';

function loadDatasets() {
  try {
    const saved = localStorage.getItem(STORAGE_KEY);
    const parsed = saved ? JSON.parse(saved) : [];
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function DatasetProvider({ children }) {
  const [datasets, setDatasets] = useState(loadDatasets);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(datasets));
    } catch (error) {
      console.error('Could not save dataset history:', error);
    }
  }, [datasets]);

  function addDataset(dataset) {
    const newDataset = {
      id: globalThis.crypto?.randomUUID
        ? globalThis.crypto.randomUUID()
        : `${Date.now()}-${Math.random()}`,
      ...dataset,
    };

    setDatasets((currentDatasets) => [newDataset, ...currentDatasets]);
  }

  function removeDataset(id) {
    setDatasets((currentDatasets) =>
      currentDatasets.filter((dataset) => dataset.id !== id),
    );
  }

  function clearDatasets() {
    setDatasets([]);
  }

  return (
    <DatasetContext.Provider
      value={{ datasets, addDataset, removeDataset, clearDatasets }}
    >
      {children}
    </DatasetContext.Provider>
  );
}

export function useDatasets() {
  const context = useContext(DatasetContext);

  if (!context) {
    throw new Error('useDatasets must be used inside DatasetProvider');
  }

  return context;
}
