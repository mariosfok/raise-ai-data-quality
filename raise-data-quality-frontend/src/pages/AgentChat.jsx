import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAgentSession } from '../context/AgentSessionContext';
import RobotIcon from '../components/agent/RobotIcon';
import MarkdownMessage from '../components/agent/MarkdownMessage';
import '../styles/AiAgent.css';

const QUICK_PROMPTS = [
  'Give me a concise summary of the dataset quality and main risks.',
  'Which rows have missing values or numeric outliers? List exact row numbers.',
  'Check for GDPR / PII privacy risks and maDMP compliance issues.',
  'Suggest non-destructive cleaning actions with before/after previews.',
];

/**
 * Dedicated full-height AI Analyst Chat page (/agent/chat).
 * Shares the active uploaded CSV session and assessment context from AgentSessionContext.
 */
export default function AgentChat() {
  const navigate = useNavigate();
  const location = useLocation();
  const {
    session,
    assessment,
    messages,
    asking,
    error,
    sendChatQuestion,
  } = useAgentSession();

  const [question, setQuestion] = useState('');
  const endRef = useRef(null);
  const consumedPromptRef = useRef(false);

  // If the user clicked "Ask AI about F1" from Quality Inspector, send it automatically once
  useEffect(() => {
    const initialPrompt = location.state?.initialPrompt;
    if (initialPrompt && session && !consumedPromptRef.current) {
      consumedPromptRef.current = true;
      sendChatQuestion(initialPrompt);
      navigate('/agent/chat', { replace: true, state: {} });
    }
  }, [location.state, session, sendChatQuestion, navigate]);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages, asking]);

  async function handleSubmit(event) {
    event.preventDefault();
    if (!question.trim() || asking) return;
    const text = question;
    setQuestion('');
    await sendChatQuestion(text);
  }

  if (!session) {
    return (
      <div className="chat-empty-page">
        <div className="chat-empty-card">
          <RobotIcon variant="avatar" size={48} />
          <span className="eyebrow">[ raise_suite · ai_analyst_chat ]</span>
          <h1>No active <span className="text-grad">dataset session</span></h1>
          <p className="agent-muted">
            Upload a CSV (and optional maDMP) in the Quality Inspector first.
            Your active dataset and assessment results will automatically appear
            here for interactive analysis.
          </p>
          <button
            type="button"
            className="primary-button"
            onClick={() => navigate('/agent')}
          >
            Go to Quality Inspector &rarr;
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="chat-workspace">
      {/* Compact active dataset context header */}
      <div className="chat-context-bar">
        <div className="chat-context-left">
          <RobotIcon variant="avatar" size={32} />
          <strong>{session.filename}</strong>
          <span className="session-stat">{session.rowCount} rows</span>
          <span className="session-stat">{session.columnCount} cols</span>
          {session.schemaUploaded && (
            <span className="agent-pill verified">maDMP</span>
          )}
          {assessment && (
            <span className="agent-pill">
              {assessment.findings?.length ?? 0} findings loaded
            </span>
          )}
        </div>

        <Link to="/agent" className="ghost-button chat-back-link">
          &larr; Back to Inspector
        </Link>
      </div>

      {error && <div className="agent-error">{error}</div>}

      {/* Full-height message canvas */}
      <div className="chat-canvas">
        {messages.length === 0 ? (
          <div className="chat-welcome">
            <h2>Ask anything about {session.filename}</h2>
            <p className="agent-muted">
              The AI Analyst executes read-only Python tools on your
              dataset — never modifying your stored CSV.
            </p>
            <div className="chat-starter-grid">
              {QUICK_PROMPTS.map((prompt) => (
                <button
                  key={prompt}
                  type="button"
                  className="chat-starter-card"
                  disabled={asking}
                  onClick={() => sendChatQuestion(prompt)}
                >
                  {prompt}
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="chat-message-list">
            {messages.map((msg, index) => (
              <div key={index} className={`agent-msg ${msg.role}`}>
                {msg.role === 'assistant' ? (
                  <MarkdownMessage content={msg.content} />
                ) : (
                  <div>{msg.content}</div>
                )}

                {msg.toolTrace?.length > 0 && (
                  <details className="agent-trace">
                    <summary>
                      Tools used ({msg.toolTrace.length})
                      {msg.elapsedSeconds != null ? ` · ${msg.elapsedSeconds}s` : ''}
                    </summary>
                    <div className="agent-trace-list">
                      {msg.toolTrace.map((step) => (
                        <div key={step.step} className="agent-trace-item">
                          #{step.step} {step.tool}({JSON.stringify(step.arguments)}) —{' '}
                          {step.status} ({step.duration_ms}ms)
                        </div>
                      ))}
                    </div>
                  </details>
                )}
              </div>
            ))}

            {asking && (
              <div className="agent-msg assistant chat-thinking">
                Running Python analysis tools&hellip;
              </div>
            )}
            <div ref={endRef} />
          </div>
        )}
      </div>

      {/* Bottom sticky composer */}
      <form className="chat-composer" onSubmit={handleSubmit}>
        <input
          type="text"
          className="agent-chat-input"
          placeholder={`Ask a question about ${session.filename}...`}
          value={question}
          onChange={(e) => setQuestion(e.target.value)}
          disabled={asking}
        />
        <button
          type="submit"
          className="primary-button"
          disabled={asking || !question.trim()}
        >
          {asking ? 'Thinking...' : 'Send'}
        </button>
      </form>
    </div>
  );
}
