import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAgentSession } from '../../context/AgentSessionContext';
import RobotIcon from './RobotIcon';
import MarkdownMessage from './MarkdownMessage';
import '../../styles/AiAgent.css';

const MINI_QUICK_PROMPTS = [
  'Summarize the main data quality risks.',
  'Show rows with invalid or missing values.',
];

/**
 * Floating bottom-right RAISE AI launcher and compact chat panel for Quality Inspector (/agent).
 * Shares the exact same session and conversation with the full AI Chat page (/agent/chat).
 */
export default function FloatingChatWidget() {
  const navigate = useNavigate();
  const { session, messages, asking, error, sendChatQuestion } = useAgentSession();

  const [isOpen, setIsOpen] = useState(false);
  const [hintDismissed, setHintDismissed] = useState(false);
  const [question, setQuestion] = useState('');
  const endRef = useRef(null);

  // Scroll to the newest message whenever the popover opens or new messages arrive
  useEffect(() => {
    if (isOpen) {
      endRef.current?.scrollIntoView({ behavior: 'smooth' });
    }
  }, [isOpen, messages, asking]);

  async function handleSubmit(event) {
    event.preventDefault();
    if (!question.trim() || asking || !session) return;
    const text = question;
    setQuestion('');
    await sendChatQuestion(text);
  }

  function handleToggle() {
    setIsOpen((prev) => !prev);
    setHintDismissed(true);
  }

  return (
    <div className="floating-chat-root">
      {/* Compact chat popover styled to match the RAISE AI card design */}
      {isOpen && (
        <div
          className="floating-chat-panel"
          role="dialog"
          aria-label="RAISE AI Chat"
        >
          <div className="floating-chat-header">
            <div className="floating-chat-title">
              <RobotIcon variant="avatar" size={36} />
              <div>
                <strong>RAISE AI</strong>
                <span className={`floating-chat-sub ${session ? 'is-online' : ''}`}>
                  {session ? `Online · ${session.filename}` : 'Online'}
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
                onClick={() => {
                  setIsOpen(false);
                  navigate('/agent/chat');
                }}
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
                  Upload a CSV dataset or connect a database table above to
                  start chatting with <strong>RAISE AI</strong>.
                </p>
              </div>
            ) : messages.length === 0 ? (
              <div className="floating-chat-empty">
                <p>
                  Ask anything about <strong>{session.filename}</strong>. You can
                  also expand this chat to full screen anytime.
                </p>
                <div className="floating-chat-prompts">
                  {MINI_QUICK_PROMPTS.map((prompt) => (
                    <button
                      key={prompt}
                      type="button"
                      className="floating-chat-pill-btn"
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
                  <div
                    key={index}
                    className={`floating-chat-bubble floating-chat-bubble--${msg.role}`}
                  >
                    {msg.role === 'assistant' ? (
                      <MarkdownMessage content={msg.content} />
                    ) : (
                      <div>{msg.content}</div>
                    )}
                  </div>
                ))}

                {asking && (
                  <div className="floating-chat-bubble floating-chat-bubble--assistant chat-thinking">
                    Running local analysis tools&hellip;
                  </div>
                )}
                <div ref={endRef} />
              </div>
            )}
          </div>

          <form className="floating-chat-form" onSubmit={handleSubmit}>
            <input
              type="text"
              className="floating-chat-input"
              value={question}
              onChange={(e) => setQuestion(e.target.value)}
              placeholder={
                session ? 'Ask about your data...' : 'Upload a dataset first...'
              }
              disabled={asking || !session}
            />
            <button
              type="submit"
              className="floating-chat-send-circle"
              disabled={asking || !session || !question.trim()}
              aria-label="Send question"
            >
              &rarr;
            </button>
          </form>
        </div>
      )}

      {/* Bottom-right launcher: optional speech bubble + peeking robot gripping the pill */}
      <div className="floating-chat-launcher">
        {!isOpen && !hintDismissed && (
          <div className="floating-chat-callout" onClick={handleToggle}>
            <span>Want me to check your data?</span>
            <button
              type="button"
              className="floating-chat-callout-close"
              aria-label="Dismiss hint"
              onClick={(e) => {
                e.stopPropagation();
                setHintDismissed(true);
              }}
            >
              &times;
            </button>
          </div>
        )}

        <div className={`floating-chat-fab-wrap ${isOpen ? 'is-open' : ''}`}>
          {/* Peeking robot grips the top edge of the teal pill button when closed */}
          {!isOpen && (
            <div className="floating-chat-peeker" aria-hidden="true">
              <RobotIcon variant="peeking" size={76} />
            </div>
          )}

          <button
            type="button"
            className={`floating-chat-fab ${isOpen ? 'is-open' : ''}`}
            onClick={handleToggle}
            aria-expanded={isOpen}
            aria-label={isOpen ? 'Close RAISE AI' : 'Ask RAISE AI'}
          >
            {isOpen ? (
              <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round">
                <line x1="6" y1="6" x2="18" y2="18" />
                <line x1="18" y1="6" x2="6" y2="18" />
              </svg>
            ) : (
              <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round">
                <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
              </svg>
            )}
            <span className="floating-chat-fab-label">
              {isOpen ? 'Close Chat' : 'Ask RAISE AI'}
            </span>
            {!isOpen && (
              <span
                className={`floating-chat-fab-dot ${session ? 'is-active' : ''}`}
                aria-hidden="true"
              >
                {messages.length > 0 ? messages.length : ''}
              </span>
            )}
          </button>
        </div>
      </div>
    </div>
  );
}
