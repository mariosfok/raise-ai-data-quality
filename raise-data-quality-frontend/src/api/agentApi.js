/**
 * API client for the Spring Boot AI Agent endpoints (/api/ai/agent/*).
 * Vite proxies all /api requests to http://localhost:8080 (see vite.config.js).
 */

const AGENT_BASE = '/api/ai/agent';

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
export async function assessAgentDataset(sessionId, includeJavaHints = true) {
  const url = `${AGENT_BASE}/assess/${encodeURIComponent(sessionId)}?includeJavaHints=${includeJavaHints}`;

  const response = await fetch(url, {
    method: 'POST',
  });

  return parseJsonResponse(response);
}

/**
 * Stream autonomous assessment progress via Server-Sent Events (SSE).
 * Calls onEvent(eventName, payload) for each live update ("phase", "tool_start", "tool_done"),
 * and resolves with the final assessment report when the "complete" event arrives.
 */
export async function assessAgentDatasetStream(
  sessionId,
  includeJavaHints = true,
  onEvent = () => {},
) {
  const url = `${AGENT_BASE}/assess/${encodeURIComponent(sessionId)}/stream?includeJavaHints=${includeJavaHints}`;

  const response = await fetch(url, {
    method: 'POST',
    headers: { Accept: 'text/event-stream' },
  });

  if (!response.ok) {
    await parseJsonResponse(response);
  }

  if (!response.body) {
    throw new Error('Streaming is not supported by this browser.');
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  let finalReport = null;

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;

    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');

    // SSE frames are separated by a blank line ("\n\n").
    let sepIndex;
    while ((sepIndex = buffer.indexOf('\n\n')) !== -1) {
      const rawFrame = buffer.slice(0, sepIndex).trim();
      buffer = buffer.slice(sepIndex + 2);

      if (!rawFrame) continue;

      let eventName = 'message';
      const dataLines = [];

      for (const line of rawFrame.split('\n')) {
        if (line.startsWith('event:')) {
          eventName = line.slice(6).trim();
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trim());
        }
      }

      if (dataLines.length === 0) continue;

      let payload;
      try {
        payload = JSON.parse(dataLines.join('\n'));
      } catch {
        payload = { raw: dataLines.join('\n') };
      }

      if (eventName === 'error') {
        throw new Error(payload?.error || 'Assessment streaming failed.');
      }
      if (eventName === 'complete') {
        finalReport = payload;
      }

      onEvent(eventName, payload);
    }
  }

  if (!finalReport) {
    throw new Error('Stream ended before the final assessment report arrived.');
  }
  return finalReport;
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
 * Connect to a relational database (PostgreSQL, MySQL, MariaDB, SQLite)
 * and list available tables.
 */
export async function connectDatabase(connectionConfig) {
  const response = await fetch('/api/database/connect', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(connectionConfig),
  });

  const data = await parseJsonResponse(response);
  if (data && data.connected === false) {
    throw new Error(data.message || 'Could not connect to database.');
  }
  return data;
}

/**
 * Read a database table and create a new AI Agent session from it.
 */
export async function uploadDatabaseTableToAgent(connectionConfig, tableName, limit = 1000) {
  const params = new URLSearchParams({
    table: tableName,
    limit: String(limit),
  });

  const response = await fetch(`/api/database/upload-to-agent?${params.toString()}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(connectionConfig),
  });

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
