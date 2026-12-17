import React from 'react';
import { Link } from 'react-router-dom';

/**
 * SafeMarkdown renders a strict Markdown subset (paragraphs, bullet/numbered lists,
 * headings, **bold**, *italic*, `inline code`, and safe links) strictly via React elements.
 * Never uses dangerouslySetInnerHTML — HTML tags like <script> or <img onerror> render as literal text.
 */
export interface SafeMarkdownProps {
  content: string;
  className?: string;
}

const INLINE_TOKEN_RE =
  /(\*\*[^*\n]+\*\*|`[^`\n]+`|\*[^*\n]+\*|\[[^\]\n]+\]\([^)\s]+\))/g;

function isSafeInternalPath(href: string): boolean {
  return (
    href.startsWith('/learner/') ||
    href.startsWith('/quizzes/') ||
    href === '/quizzes'
  );
}

function isSafeExternalUrl(href: string): boolean {
  return href.startsWith('https://') || href.startsWith('http://');
}

function renderInlineNodes(text: string, keyPrefix: string): React.ReactNode[] {
  const nodes: React.ReactNode[] = [];
  let lastIndex = 0;
  let match: RegExpExecArray | null;
  const regex = new RegExp(INLINE_TOKEN_RE.source, 'g');

  while ((match = regex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      nodes.push(text.slice(lastIndex, match.index));
    }

    const token = match[0];
    const tokenKey = `${keyPrefix}-${match.index}`;

    if (token.startsWith('**') && token.endsWith('**') && token.length > 4) {
      nodes.push(
        <strong key={tokenKey} className="font-bold text-foreground">
          {token.slice(2, -2)}
        </strong>
      );
    } else if (token.startsWith('`') && token.endsWith('`') && token.length > 2) {
      nodes.push(
        <code
          key={tokenKey}
          className="px-1.5 py-0.5 rounded-sm bg-muted border border-border/40 font-mono text-xs"
        >
          {token.slice(1, -1)}
        </code>
      );
    } else if (token.startsWith('*') && token.endsWith('*') && token.length > 2) {
      nodes.push(
        <em key={tokenKey} className="italic">
          {token.slice(1, -1)}
        </em>
      );
    } else if (token.startsWith('[')) {
      const closeBracket = token.indexOf('](');
      const label = token.slice(1, closeBracket);
      const href = token.slice(closeBracket + 2, -1);

      if (isSafeInternalPath(href)) {
        nodes.push(
          <Link
            key={tokenKey}
            to={href}
            className="font-semibold text-primary underline underline-offset-2 hover:opacity-80"
          >
            {label}
          </Link>
        );
      } else if (isSafeExternalUrl(href)) {
        nodes.push(
          <a
            key={tokenKey}
            href={href}
            target="_blank"
            rel="noopener noreferrer"
            className="font-semibold underline underline-offset-2 hover:opacity-80"
          >
            {label}
          </a>
        );
      } else {
        nodes.push(label);
      }
    } else {
      nodes.push(token);
    }

    lastIndex = regex.lastIndex;
  }

  if (lastIndex < text.length) {
    nodes.push(text.slice(lastIndex));
  }

  return nodes;
}

export function SafeMarkdown({ content, className }: SafeMarkdownProps) {
  const lines = content.replace(/\r\n/g, '\n').split('\n');
  const blocks: React.ReactNode[] = [];
  let listItems: { ordered: boolean; text: string }[] = [];
  let paragraphLines: string[] = [];

  const flushParagraph = (idx: number) => {
    if (paragraphLines.length === 0) return;
    const joined = paragraphLines.join('\n');
    paragraphLines = [];
    blocks.push(
      <p key={`p-${idx}`} className="leading-relaxed whitespace-pre-wrap break-words">
        {renderInlineNodes(joined, `p-${idx}`)}
      </p>
    );
  };

  const flushList = (idx: number) => {
    if (listItems.length === 0) return;
    const isOrdered = listItems[0].ordered;
    const items = listItems;
    listItems = [];
    const ListTag = isOrdered ? 'ol' : 'ul';
    blocks.push(
      <ListTag
        key={`list-${idx}`}
        className={
          isOrdered
            ? 'list-decimal pl-5 space-y-1 leading-relaxed'
            : 'list-disc pl-5 space-y-1 leading-relaxed'
        }
      >
        {items.map((item, itemIdx) => (
          <li key={`li-${idx}-${itemIdx}`} className="break-words">
            {renderInlineNodes(item.text, `li-${idx}-${itemIdx}`)}
          </li>
        ))}
      </ListTag>
    );
  };

  lines.forEach((rawLine, lineIdx) => {
    const trimmed = rawLine.trim();
    if (!trimmed) {
      flushParagraph(lineIdx);
      flushList(lineIdx);
      return;
    }

    const headingMatch = /^(#{1,3})\s+(.+)$/.exec(trimmed);
    if (headingMatch) {
      flushParagraph(lineIdx);
      flushList(lineIdx);
      blocks.push(
        <p key={`h-${lineIdx}`} className="font-bold text-foreground pt-1">
          {renderInlineNodes(headingMatch[2], `h-${lineIdx}`)}
        </p>
      );
      return;
    }

    const bulletMatch = /^[-*•]\s+(.+)$/.exec(trimmed);
    if (bulletMatch) {
      flushParagraph(lineIdx);
      if (listItems.length > 0 && listItems[0].ordered) {
        flushList(lineIdx);
      }
      listItems.push({ ordered: false, text: bulletMatch[1] });
      return;
    }

    const orderedMatch = /^\d+\.\s+(.+)$/.exec(trimmed);
    if (orderedMatch) {
      flushParagraph(lineIdx);
      if (listItems.length > 0 && !listItems[0].ordered) {
        flushList(lineIdx);
      }
      listItems.push({ ordered: true, text: orderedMatch[1] });
      return;
    }

    flushList(lineIdx);
    paragraphLines.push(rawLine);
  });

  flushParagraph(lines.length);
  flushList(lines.length + 1);

  return <div className={className || 'space-y-2 text-sm'}>{blocks}</div>;
}
