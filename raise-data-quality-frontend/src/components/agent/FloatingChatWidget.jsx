import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAgentSession } from '../../context/AgentSessionContext';
import MarkdownMessage from './MarkdownMessage';

const MINI_QUICK_PROMPTS = [
  'Summarize the main data quality risks.',
  'List rows with missing values or outliers.',
];

/**
 * Floating bottom-right chat launcher and compact popover for Quality Inspector (/agent).
 * Shares the exact same session and messages as the full AI Chat page (/agent/chat).
 */
export default function FloatingChatWidget() {
  const navigate = useNavigate();
  const { session, messages, asking, error, sendChatQuestion } = useAgentSession();

  const [isOpen, setIsOpen] = useState(false);
  const [question, setQuestion] = useState('');
  const endRef = useRef(null);

  // Scroll to the newest message whenever the popover opens or new messages arrive
  useEffect(() => {
    if (isOpen) {
      endRef.current?.scrollIntoView({ behavior: 'smooth' });
    }
  }, [isOpen, messages, asking]);

  // Send the user's question through the shared AgentSessionContext
  async function handleSubmit(event) {
    event.preventDefault();
    if (!question.trim() || asking || !session) return;
    const text = question;
    setQuestion('');
    await sendChatQuestion(text);
  }

  return (
    <div className="floating-chat-root">
      {/* Compact chat popover shown when open */}
      {isOpen && (
        <div
          className="floating-chat-panel"
          role="dialog"
          aria-label="AI Analyst Mini Chat"
        >
          <div className="floating-chat-header">
            <div className="floating-chat-title">
              <span
                className={`floating-chat-dot ${session ? 'is-live' : ''}`}
                aria-hidden="true"
              />
              <div>
                <strong>AI Analyst</strong>
                <span className="floating-chat-sub">
                  {session ? session.filename : 'No active dataset'}
                </span>
              </div>
            </div>

            <div className="floating-chat-actions">
              {/* Expand button opens the full-page AI Chat view (/agent/chat) */}
              <button
                type="button"
                className="floating-chat-icon-btn"
                title="Expand to full AI Chat"
                aria-label="Expand to full AI Chat"
                onClick={() => navigate('/agent/chat')}
              >
                <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
                  <polyline points="12 3 17 3 17 8" />
                  <polyline points="8 17 3 17 3 12" />
                  <line x1="17" y1="3" x2="11" y2="9" />
                  <line x1="3" y1="17" x2="9" y2="11" />
                </svg>
              </button>

              <button
                type="button"
                className="floating-chat-icon-btn"
                title="Close chat"
                aria-label="Close chat"
                onClick={() => setIsOpen(false)}
              >
                <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round">
                  <line x1="5" y1="5" x2="15" y2="15" />
                  <line x1="15" y1="5" x2="5" y2="15" />
                </svg>
              </button>
            </div>
          </div>

          <div className="floating-chat-body">
            {error && <div className="agent-error floating-chat-error">{error}</div>}

            {!session ? (
              <div className="floating-chat-empty">
                <p>
                  Upload a CSV dataset or connect a database table to start
                  chatting with the AI Analyst.
                </p>
              </div>
            ) : messages.length === 0 ? (
              <div className="floating-chat-empty">
                <p>
                  Ask anything about <strong>{session.filename}</strong>. Your
                  conversation stays synced if you expand to full screen.
                </p>
                <div className="floating-chat-prompts">
                  {MINI_QUICK_PROMPTS.map((prompt) => (
                    <button
                      key={prompt}
                      type="button"
                      className="floating-chat-prompt-btn"
                      disabled={asking}
                      onClick={() => sendChatQuestion(prompt)}
                    >
                      {prompt}
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <div className="floating-chat-messages">
                {messages.map((msg, index) => (
                  <div key={index} className={`agent-msg ${msg.role} floating-chat-msg`}>
                    {msg.role === 'assistant' ? (
                      <MarkdownMessage content={msg.content} />
                    ) : (
                      <div>{msg.content}</div>
                    )}
                  </div>
                ))}

                {asking && (
                  <div className="agent-msg assistant chat-thinking floating-chat-msg">
                    Running local analysis tools&hellip;
                  </div>
                )}
                <div ref={endRef} />
              </div>
            )}
          </div>

          {session && (
            <form className="floating-chat-form" onSubmit={handleSubmit}>
              <input
                type="text"
                className="floating-chat-input"
                value={question}
                onChange={(e) => setQuestion(e.target.value)}
                placeholder="Ask anything about this dataset..."
                disabled={asking}
              />
              <button
                type="submit"
                className="floating-chat-send"
                disabled={asking || !question.trim()}
              >
                Send
              </button>
            </form>
          )}
        </div>
      )}

      {/* Bottom-right floating action button (FAB) */}
      <button
        type="button"
        className={`floating-chat-fab ${isOpen ? 'is-open' : ''}`}
        onClick={() => setIsOpen((prev) => !prev)}
        aria-expanded={isOpen}
        aria-label={isOpen ? 'Close AI Chat' : 'Open AI Chat'}
        title={isOpen ? 'Close AI Chat' : 'Open AI Chat'}
      >
        {isOpen ? (
          <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round">
            <line x1="6" y1="6" x2="18" y2="18" />
            <line x1="18" y1="6" x2="6" y2="18" />
          </svg>
        ) : (
          <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
          </svg>
        )}
        <span className="floating-chat-fab-label">AI Chat</span>
        {session && !isOpen && (
          <span className="floating-chat-fab-badge" aria-hidden="true">
            {messages.length > 0 ? messages.length : ''}
          </span>
        )}
      </button>
    </div>
  );
}
