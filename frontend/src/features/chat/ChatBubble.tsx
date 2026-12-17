import { lazy, Suspense, useEffect, useRef } from 'react';
import { MessageCircle } from 'lucide-react';
import { Button } from '@/components/atoms/Button';

const ChatPanel = lazy(() => import('./ChatPanel').then(module => ({ default: module.ChatPanel })));
const titleId = 'toeic-chat-title';

interface ChatBubbleProps {
  open: boolean;
  activeConversationId: string | null;
  onSelectConversation: (id: string | null) => void;
  onOpenChange: (open: boolean) => void;
}

export function ChatBubble({ open, activeConversationId, onSelectConversation, onOpenChange }: ChatBubbleProps) {
  const triggerRef = useRef<HTMLButtonElement>(null);
  const hasOpened = useRef(false);

  useEffect(() => {
    if (open) {
      hasOpened.current = true;
    } else if (hasOpened.current) {
      triggerRef.current?.focus({ preventScroll: true });
    }
  }, [open]);

  useEffect(() => {
    if (!open) return;
    function handleEscape(event: KeyboardEvent) {
      if (event.key === 'Escape' && !event.defaultPrevented) onOpenChange(false);
    }
    window.addEventListener('keydown', handleEscape);
    return () => window.removeEventListener('keydown', handleEscape);
  }, [open, onOpenChange]);

  return (
    <>
      <Button
        ref={triggerRef}
        type="button"
        size="icon"
        hidden={open}
        className="fixed bottom-[max(1rem,env(safe-area-inset-bottom))] right-4 z-30 h-14 w-14 rounded-full border-2 shadow-none sm:bottom-6 sm:right-6 [&[hidden]]:hidden"
        aria-label="Mở trợ lý TOEIC"
        aria-haspopup="dialog"
        aria-expanded={open}
        onClick={() => onOpenChange(true)}
      >
        <MessageCircle className="h-7 w-7" aria-hidden="true" />
      </Button>
      {(open || hasOpened.current) && (
        <div
          role="dialog"
          aria-labelledby={titleId}
          hidden={!open}
          className="fixed inset-x-0 bottom-0 z-40 h-[min(90dvh,42rem)] overflow-hidden rounded-t-xl border-2 border-border bg-surface pb-[env(safe-area-inset-bottom)] sm:bottom-6 sm:left-auto sm:right-6 sm:h-[min(35rem,calc(100dvh-3rem))] sm:w-[380px] sm:rounded-lg sm:pb-0"
        >
          <Suspense fallback={
            <div className="flex items-center justify-between p-3">
              <h2 id={titleId}>Trợ lý TOEIC</h2>
              <Button type="button" onClick={() => onOpenChange(false)}>Đóng</Button>
              <span role="status">Đang tải…</span>
            </div>
          }>
            <ChatPanel
              open={open}
              titleId={titleId}
              activeConversationId={activeConversationId}
              onSelectConversation={onSelectConversation}
              onClose={() => onOpenChange(false)}
            />
          </Suspense>
        </div>
      )}
    </>
  );
}
