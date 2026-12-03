import React from 'react';

/**
 * Parses inline markdown (**bold** and `inline code`) into safe React nodes
 * without using dangerouslySetInnerHTML.
 */
function renderInline(text) {
  const parts = [];
  const regex = /(\*\*[^*]+\*\*|`[^`]+`)/g;
  let lastIndex = 0;
  let match;
  let key = 0;

  while ((match = regex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      parts.push(text.slice(lastIndex, match.index));
    }
    const token = match[0];
    if (token.startsWith('**') && token.endsWith('**')) {
      parts.push(<strong key={key++}>{token.slice(2, -2)}</strong>);
    } else if (token.startsWith('`') && token.endsWith('`')) {
      parts.push(
        <code key={key++} className="md-inline-code">
          {token.slice(1, -1)}
        </code>,
      );
    }
    lastIndex = regex.lastIndex;
  }

  if (lastIndex < text.length) {
    parts.push(text.slice(lastIndex));
  }
  return parts;
}

/**
 * Lightweight, XSS-safe Markdown renderer for AI Analyst chat responses.
 * Supports headings (###), bullet lists (- / *), numbered lists (1.),
 * bold (**text**), inline code (`code`), and paragraphs.
 */
export default function MarkdownMessage({ content }) {
  if (!content) return null;

  const lines = String(content).replace(/\r\n/g, '\n').split('\n');
  const blocks = [];
  let i = 0;
  let key = 0;

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    // Skip blank lines
    if (!trimmed) {
      i++;
      continue;
    }

    // Heading (#, ##, ###, ####)
    const headingMatch = trimmed.match(/^(#{1,4})\s+(.+)$/);
    if (headingMatch) {
      const level = headingMatch[1].length;
      const headingText = headingMatch[2].replace(/:$/, '');
      blocks.push(
        <div key={key++} className={`md-heading md-h${level}`}>
          {renderInline(headingText)}
        </div>,
      );
      i++;
      continue;
    }

    // Bullet list (- item or * item, including indented sub-items)
    if (/^\s*[-*]\s+/.test(line)) {
      const items = [];
      while (i < lines.length && /^\s*[-*]\s+/.test(lines[i])) {
        const isNested = /^\s{2,}[-*]\s+/.test(lines[i]);
        const itemText = lines[i].replace(/^\s*[-*]\s+/, '');
        items.push(
          <li key={items.length} className={isNested ? 'md-sub-item' : ''}>
            {renderInline(itemText)}
          </li>,
        );
        i++;
      }
      blocks.push(
        <ul key={key++} className="md-list">
          {items}
        </ul>,
      );
      continue;
    }

    // Ordered list (1. item)
    if (/^\s*\d+\.\s+/.test(line)) {
      const items = [];
      while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
        const itemText = lines[i].replace(/^\s*\d+\.\s+/, '');
        items.push(<li key={items.length}>{renderInline(itemText)}</li>);
        i++;
      }
      blocks.push(
        <ol key={key++} className="md-list md-ordered">
          {items}
        </ol>,
      );
      continue;
    }

    // Regular paragraph (group consecutive plain lines)
    const paraLines = [];
    while (
      i < lines.length &&
      lines[i].trim() &&
      !/^#{1,4}\s+/.test(lines[i].trim()) &&
      !/^\s*[-*]\s+/.test(lines[i]) &&
      !/^\s*\d+\.\s+/.test(lines[i])
    ) {
      paraLines.push(lines[i].trim());
      i++;
    }
    blocks.push(
      <p key={key++} className="md-paragraph">
        {renderInline(paraLines.join(' '))}
      </p>,
    );
  }

  return <div className="md-content">{blocks}</div>;
}
