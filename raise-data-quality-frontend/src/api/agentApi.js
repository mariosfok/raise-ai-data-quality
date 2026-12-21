/**
 * API client for the Spring Boot AI Agent endpoints (/api/ai/agent/*).
 * Vite proxies all /api requests to http://localhost:8080 (see vite.config.js).
 */

// Empty locally (Vite/Nginx proxy handles /api); set VITE_API_URL on Vercel to point to Render
export const API_BASE = (import.meta.env.VITE_API_URL || '').replace(/\/+$/, '');
const AGENT_BASE = `${API_BASE}/api/ai/agent`;

async function parseJsonResponse(response) {
  const text = await response.text();
  let data = null;

  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { error: text };
    }
  }

  if (!response.ok) {
    const message = data?.error || data?.detail || `Request failed (${response.status})`;
    throw new Error(message);
  }

  return data;
}

/**
 * Upload a CSV file (plus optional metadata and maDMP JSON files)
 * to create a new AI Agent session.
 */
export async function uploadAgentDataset(datasetFile, metadataFile = null, madmpFile = null) {
  const formData = new FormData();
  formData.append('dataset', datasetFile);

  if (metadataFile) {
    formData.append('metadata', metadataFile);
  }
  if (madmpFile) {
    formData.append('madmp', madmpFile);
  }

  const response = await fetch(`${AGENT_BASE}/upload`, {
    method: 'POST',
    body: formData,
  });

  return parseJsonResponse(response);
}

/**
 * Run the autonomous 3-phase Data Quality assessment for an uploaded session.
 */
export async function assessAgentDataset(sessionId) {
  const url = `${AGENT_BASE}/assess/${encodeURIComponent(sessionId)}`;

  const response = await fetch(url, {
    method: 'POST',
  });

  return parseJsonResponse(response);
}

/**
 * Send a natural-language question to the AI Agent for an existing session.
 */
export async function askAgentQuestion(sessionId, question) {
  const response = await fetch(`${AGENT_BASE}/chat`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      sessionId,
      question,
    }),
  });

  return parseJsonResponse(response);
}

/**
 * Fetch the first N rows (1-based row numbers) of an uploaded dataset for table preview.
 */
export async function getAgentDatasetPreview(sessionId, limit = 100) {
  const url = `${AGENT_BASE}/datasets/${encodeURIComponent(sessionId)}/preview?limit=${limit}`;

  const response = await fetch(url);
  return parseJsonResponse(response);
}

/**
 * Delete the dataset session from both Spring Boot and the Python agent.
 */
export async function deleteAgentDataset(sessionId) {
  const response = await fetch(`${AGENT_BASE}/datasets/${encodeURIComponent(sessionId)}`, {
    method: 'DELETE',
  });

  return parseJsonResponse(response);
}

// --------------------------------------------------
// DATABASE JDBC CONNECTOR ENDPOINTS (/api/database/*)
// --------------------------------------------------

const DATABASE_BASE = `${API_BASE}/api/database`;

/**
 * Open a read-only JDBC connection via Spring Boot and list available tables & columns.
 */
export async function connectDatabase(connectionRequest) {
  const response = await fetch(`${DATABASE_BASE}/connect`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(connectionRequest),
  });

  return parseJsonResponse(response);
}

/**
 * Extract a table from PostgreSQL/MySQL via Spring Boot and run the full Python AI Quality Assessment.
 */
export async function runDatabaseQualityCheck(connectionRequest, tableName, limit = 10000) {
  const params = new URLSearchParams({
    table: tableName,
    limit: String(limit),
  });

  const response = await fetch(`${DATABASE_BASE}/quality-check?${params.toString()}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(connectionRequest),
  });

  return parseJsonResponse(response);
}
