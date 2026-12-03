import { createContext, useContext, useState } from 'react';
import {
  askAgentQuestion,
  assessAgentDataset,
  deleteAgentDataset,
  getAgentDatasetPreview,
  uploadAgentDataset,
} from '../api/agentApi';

const AgentSessionContext = createContext(null);

/**
 * Shares the active dataset session, preview table, assessment report,
 * and chat messages across Quality Inspector (/agent) and AI Chat (/agent/chat).
 */
export function AgentSessionProvider({ children }) {
  const [session, setSession] = useState(null);
  const [preview, setPreview] = useState(null);
  const [assessment, setAssessment] = useState(null);
  const [messages, setMessages] = useState([]);

  const [uploading, setUploading] = useState(false);
  const [assessing, setAssessing] = useState(false);
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState('');

  async function uploadSession(csvFile, metadataFile, madmpFile) {
    setError('');
    setUploading(true);
    try {
      const data = await uploadAgentDataset(csvFile, metadataFile, madmpFile);
      setSession(data);
      setAssessment(null);
      setMessages([]);
      try {
        const previewData = await getAgentDatasetPreview(data.sessionId, 100);
        setPreview(previewData);
      } catch {
        setPreview(null);
      }
      return data;
    } catch (err) {
      setError(err.message);
      throw err;
    } finally {
      setUploading(false);
    }
  }

  async function runAssessment() {
    if (!session?.sessionId) return null;
    setError('');
    setAssessing(true);
    try {
      const report = await assessAgentDataset(session.sessionId);
      setAssessment(report);
      return report;
    } catch (err) {
      setError(err.message);
      return null;
    } finally {
      setAssessing(false);
    }
  }

  async function sendChatQuestion(text) {
    const trimmed = text.trim();
    if (!trimmed || !session?.sessionId) return;

    setError('');
    setAsking(true);
    setMessages((prev) => [...prev, { role: 'user', content: trimmed }]);

    try {
      const data = await askAgentQuestion(session.sessionId, trimmed);
      setMessages((prev) => [
        ...prev,
        {
          role: 'assistant',
          content: data.answer,
          toolTrace: data.toolTrace || [],
          elapsedSeconds: data.elapsedSeconds,
        },
      ]);
    } catch (err) {
      setError(err.message);
      setMessages((prev) => prev.slice(0, -1));
    } finally {
      setAsking(false);
    }
  }

  async function resetSession() {
    if (session?.sessionId) {
      try {
        await deleteAgentDataset(session.sessionId);
      } catch {
        // Ignore cleanup errors if the session already expired.
      }
    }
    setSession(null);
    setPreview(null);
    setAssessment(null);
    setMessages([]);
    setError('');
  }

  return (
    <AgentSessionContext.Provider
      value={{
        session,
        preview,
        assessment,
        messages,
        uploading,
        assessing,
        asking,
        error,
        setError,
        uploadSession,
        runAssessment,
        sendChatQuestion,
        resetSession,
      }}
    >
      {children}
    </AgentSessionContext.Provider>
  );
}

export function useAgentSession() {
  const ctx = useContext(AgentSessionContext);
  if (!ctx) {
    throw new Error('useAgentSession must be used inside AgentSessionProvider');
  }
  return ctx;
}
