import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import * as Dialog from '@radix-ui/react-dialog';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  BookOpen,
  Bot,
  Layers,
  Lightbulb,
  Menu,
  MessageSquarePlus,
  RotateCcw,
  Send,
  Sparkles,
  Trash2,
  X,
} from 'lucide-react';
import {
  ChatbotApiError,
  ChatCapabilities,
  ChatConversation,
  ChatMessageItem,
  ChatSourceRef,
  createChatConversation,
  deleteChatConversation,
  getChatCapabilities,
  listChatConversations,
  listChatMessages,
  sendChatMessage,
} from '@/api/chatbot';
import { Button } from '@/components/atoms/Button';
import { Badge } from '@/components/atoms/Badge';
import { useAuth } from '@/features/auth/AuthContext';
import { SafeMarkdown } from '@/features/chat/SafeMarkdown';
import { formatChatWarning } from '@/features/chat/chatWarnings';
import { cn } from '@/lib/utils';

const MAX_MESSAGE_CHARS = 1000;

interface FailedTurnDraft {
  conversationId: string;
  clientMessageId: string;
  message: string;
  errorMessage: string;
  createdAt: string;
  isServicePaused?: boolean;
}

function generateClientMessageId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

function formatMessageTime(iso: string): string {
  try {
    const dt = new Date(iso);
    if (Number.isNaN(dt.getTime())) return '';
    return dt.toLocaleTimeString('vi-VN', {
      hour: '2-digit',
      minute: '2-digit',
    });
  } catch {
    return '';
  }
}

function SourceChips({ sources }: { sources: ChatSourceRef[] }) {
  if (!sources || sources.length === 0) return null;

  return (
    <div className="mt-2.5 pt-2 border-t border-border/30 flex flex-wrap gap-1.5">
      {sources.map(src => {
        const key = `${src.type}-${src.refId}`;
        if (src.type === 'VOCABULARY') {
          const targetDeckId = src.deckId;
          if (targetDeckId) {
            return (
              <Link
                key={key}
                to={`/learner/vocabulary/decks/${encodeURIComponent(targetDeckId)}`}
                className="inline-flex items-center gap-1 px-2 py-0.5 rounded-sm text-xs font-semibold bg-surface border border-border hover:bg-muted transition-colors"
              >
                <Layers className="h-3 w-3 text-primary shrink-0" aria-hidden="true" />
                <span>Từ vựng: {src.label}</span>
              </Link>
            );
          }
          return (
            <Badge key={key} variant="outline" className="gap-1">
              <Layers className="h-3 w-3" aria-hidden="true" />
              <span>Từ vựng: {src.label}</span>
            </Badge>
          );
        }

        if (src.type === 'CATALOG') {
          return (
            <Link
              key={key}
              to={`/quizzes/${encodeURIComponent(src.refId)}`}
              className="inline-flex items-center gap-1 px-2 py-0.5 rounded-sm text-xs font-semibold bg-surface border border-border hover:bg-muted transition-colors"
            >
              <BookOpen className="h-3 w-3 text-primary shrink-0" aria-hidden="true" />
              <span>Đề luyện: {src.label}</span>
            </Link>
          );
        }

        return (
          <Badge key={key} variant="secondary" className="gap-1">
            <Lightbulb className="h-3 w-3 text-warning-foreground shrink-0" aria-hidden="true" />
            <span>Mẹo: {src.label}</span>
          </Badge>
        );
      })}
    </div>
  );
}

export function ChatPage() {
  const { logout } = useAuth();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [searchParams, setSearchParams] = useSearchParams();

  const activeConversationId = searchParams.get('c');

  const [inputText, setInputText] = useState('');
  const [pendingText, setPendingText] = useState<string | null>(null);
  const [failedDraft, setFailedDraft] = useState<FailedTurnDraft | null>(null);
  const [bannerError, setBannerError] = useState<string | null>(null);
  const [rateLimitCountdown, setRateLimitCountdown] = useState<number>(0);
  const [isMobileDrawerOpen, setIsMobileDrawerOpen] = useState(false);

  const textareaRef = useRef<HTMLTextAreaElement | null>(null);
  const logContainerRef = useRef<HTMLDivElement | null>(null);
  const isUserScrolledUpRef = useRef(false);

  const handleAuthRedirect = useCallback(() => {
    logout();
    navigate('/login', { replace: true });
  }, [logout, navigate]);

  // Rate limit countdown timer (UI-06)
  useEffect(() => {
    if (rateLimitCountdown <= 0) return;
    const timer = window.setInterval(() => {
      setRateLimitCountdown(prev => (prev <= 1 ? 0 : prev - 1));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [rateLimitCountdown]);

  // Capabilities query (UI-10 + service availability check)
  const capabilitiesQuery = useQuery<ChatCapabilities>({
    queryKey: ['chatbot-capabilities'],
    queryFn: getChatCapabilities,
    retry: false,
    staleTime: 60_000,
  });
  const llmMode = capabilitiesQuery.data?.llmMode;

  // Conversations list query
  const conversationsQuery = useQuery({
    queryKey: ['chatbot-conversations'],
    queryFn: () => listChatConversations(null, 30),
    retry: false,
  });

  useEffect(() => {
    const err = capabilitiesQuery.error || conversationsQuery.error;
    if (err instanceof ChatbotApiError && err.status === 401) {
      handleAuthRedirect();
    }
  }, [capabilitiesQuery.error, conversationsQuery.error, handleAuthRedirect]);

  // Messages query for selected conversation (UI-11)
  const messagesQuery = useQuery({
    queryKey: ['chatbot-messages', activeConversationId],
    queryFn: () => listChatMessages(activeConversationId!, null, 100),
    enabled: Boolean(activeConversationId),
    retry: false,
  });

  useEffect(() => {
    const err = messagesQuery.error;
    if (err instanceof ChatbotApiError) {
      if (err.status === 401) {
        handleAuthRedirect();
      } else if (err.status === 404) {
        setBannerError('Hội thoại không tồn tại hoặc đã bị xóa');
        setSearchParams({}, { replace: true });
      }
    }
  }, [messagesQuery.error, handleAuthRedirect, setSearchParams]);

  const isServiceUnavailable = useMemo(() => {
    const checkErr = (e: unknown) =>
      e instanceof ChatbotApiError && (e.status === 502 || e.status === 503);
    return (
      checkErr(capabilitiesQuery.error) || checkErr(conversationsQuery.error)
    );
  }, [capabilitiesQuery.error, conversationsQuery.error]);

  const suggestionChips = useMemo(() => {
    const caps = capabilitiesQuery.data;
    const chips: string[] = ['Bạn giúp được gì?'];
    if (caps?.vocabulary) {
      chips.push('negotiate nghĩa là gì?');
    }
    if (caps?.tips) {
      chips.push('Mẹo làm Part 5 phân biệt despite và although');
    }
    if (caps?.practice) {
      chips.push('Có đề Part 3 nào để luyện?');
    }
    return chips;
  }, [capabilitiesQuery.data]);

  const selectConversation = (id: string | null) => {
    setBannerError(null);
    setFailedDraft(null);
    if (id) {
      setSearchParams({ c: id });
    } else {
      setSearchParams({});
    }
    setIsMobileDrawerOpen(false);
  };

  const createMutation = useMutation({
    mutationFn: () => createChatConversation(),
    onSuccess: created => {
      queryClient.invalidateQueries({ queryKey: ['chatbot-conversations'] });
      selectConversation(created.id);
      window.setTimeout(() => textareaRef.current?.focus(), 0);
    },
    onError: err => {
      if (err instanceof ChatbotApiError && err.status === 401) {
        handleAuthRedirect();
        return;
      }
      if (
        err instanceof ChatbotApiError &&
        (err.status === 502 || err.status === 503)
      ) {
        setBannerError('Trợ lý đang tạm ngưng, vui lòng quay lại sau');
        return;
      }
      setBannerError('Không thể tạo hội thoại mới. Vui lòng thử lại.');
    },
  });

  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteChatConversation(id),
    onSuccess: (_data, deletedId) => {
      queryClient.invalidateQueries({ queryKey: ['chatbot-conversations'] });
      queryClient.removeQueries({ queryKey: ['chatbot-messages', deletedId] });
      if (activeConversationId === deletedId) {
        selectConversation(null);
      }
    },
    onError: err => {
      if (err instanceof ChatbotApiError && err.status === 401) {
        handleAuthRedirect();
        return;
      }
      if (err instanceof ChatbotApiError && err.status === 404) {
        queryClient.invalidateQueries({ queryKey: ['chatbot-conversations'] });
        selectConversation(null);
        setBannerError('Hội thoại không tồn tại hoặc đã bị xóa');
        return;
      }
      setBannerError('Không thể xóa hội thoại lúc này. Vui lòng thử lại.');
    },
  });

  const sendMutation = useMutation({
    mutationFn: async (vars: {
      conversationId: string | null;
      clientMessageId: string;
      message: string;
    }) => {
      let targetConvId = vars.conversationId;
      if (!targetConvId) {
        const created = await createChatConversation();
        targetConvId = created.id;
        setSearchParams({ c: created.id }, { replace: true });
      }
      const response = await sendChatMessage(targetConvId, {
        clientMessageId: vars.clientMessageId,
        message: vars.message,
      });
      return { conversationId: targetConvId, response };
    },
    onMutate: vars => {
      setBannerError(null);
      setPendingText(vars.message);
    },
    onSuccess: ({ conversationId }) => {
      setPendingText(null);
      setFailedDraft(null);
      queryClient.invalidateQueries({ queryKey: ['chatbot-conversations'] });
      queryClient.invalidateQueries({
        queryKey: ['chatbot-messages', conversationId],
      });
      window.setTimeout(() => textareaRef.current?.focus(), 0);
    },
    onError: (err, vars) => {
      setPendingText(null);
      const targetConv = vars.conversationId || activeConversationId || '';

      if (err instanceof ChatbotApiError) {
        if (err.status === 401) {
          handleAuthRedirect();
          return;
        }
        if (err.status === 404) {
          setBannerError('Hội thoại không tồn tại hoặc đã bị xóa');
          selectConversation(null);
          return;
        }
        if (err.status === 409) {
          setBannerError('Câu trước đang được xử lý, vui lòng đợi');
          setFailedDraft({
            conversationId: targetConv,
            clientMessageId: vars.clientMessageId,
            message: vars.message,
            errorMessage: 'Câu trước đang được xử lý, vui lòng đợi',
            createdAt: new Date().toISOString(),
          });
          return;
        }
        if (err.status === 429) {
          const waitSec = err.retryAfterSeconds ?? 5;
          setRateLimitCountdown(waitSec);
          setFailedDraft({
            conversationId: targetConv,
            clientMessageId: vars.clientMessageId,
            message: vars.message,
            errorMessage: `Bạn đang gửi quá nhanh, vui lòng thử lại sau ${waitSec} giây`,
            createdAt: new Date().toISOString(),
          });
          return;
        }
        if (err.status === 502 || err.status === 503) {
          setFailedDraft({
            conversationId: targetConv,
            clientMessageId: vars.clientMessageId,
            message: vars.message,
            errorMessage: 'Trợ lý đang tạm ngưng, vui lòng quay lại sau',
            createdAt: new Date().toISOString(),
            isServicePaused: true,
          });
          return;
        }
      }

      setFailedDraft({
        conversationId: targetConv,
        clientMessageId: vars.clientMessageId,
        message: vars.message,
        errorMessage:
          'Không thể gửi tin nhắn do lỗi kết nối hoặc quá thời gian chờ.',
        createdAt: new Date().toISOString(),
      });
    },
  });

  const messages: ChatMessageItem[] = messagesQuery.data?.items ?? [];

  // Auto-scroll to newest message unless user scrolled up (Brief 5.1)
  useEffect(() => {
    const el = logContainerRef.current;
    if (!el || isUserScrolledUpRef.current) return;
    if (typeof el.scrollTo === 'function') {
      el.scrollTo({ top: el.scrollHeight, behavior: 'auto' });
    } else {
      el.scrollTop = el.scrollHeight;
    }
  }, [messages.length, pendingText, failedDraft]);

  const handleLogScroll = () => {
    const el = logContainerRef.current;
    if (!el) return;
    const distanceFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isUserScrolledUpRef.current = distanceFromBottom > 80;
  };

  const submitNewTurn = (rawText: string) => {
    const trimmed = rawText.trim();
    if (
      !trimmed ||
      trimmed.length > MAX_MESSAGE_CHARS ||
      sendMutation.isPending
    ) {
      return;
    }
    isUserScrolledUpRef.current = false;
    const clientMessageId = generateClientMessageId();
    setInputText('');
    setFailedDraft(null);
    sendMutation.mutate({
      conversationId: activeConversationId,
      clientMessageId,
      message: trimmed,
    });
  };

  const handleRetryFailedTurn = () => {
    if (!failedDraft || sendMutation.isPending || rateLimitCountdown > 0) {
      return;
    }
    sendMutation.mutate({
      conversationId: failedDraft.conversationId || activeConversationId,
      clientMessageId: failedDraft.clientMessageId,
      message: failedDraft.message,
    });
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      submitNewTurn(inputText);
    }
  };

  const conversations: ChatConversation[] = conversationsQuery.data?.items ?? [];

  const renderConversationSidebarContent = () => (
    <div className="flex flex-col h-full">
      <div className="p-3 border-b border-border flex items-center justify-between gap-2">
        <span className="text-xs font-bold uppercase tracking-wider text-ink-muted">
          Lịch sử trò chuyện
        </span>
        <Button
          variant="primary"
          size="sm"
          onClick={() => createMutation.mutate()}
          disabled={createMutation.isPending || sendMutation.isPending}
          aria-label="Tạo hội thoại mới"
        >
          <MessageSquarePlus className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Mới</span>
        </Button>
      </div>

      <div className="flex-1 overflow-y-auto p-2 space-y-1.5">
        {conversationsQuery.isLoading ? (
          <div className="space-y-2 p-1" data-testid="conversations-skeleton">
            <div className="h-11 rounded-md bg-muted animate-pulse motion-reduce:animate-none" />
            <div className="h-11 rounded-md bg-muted animate-pulse motion-reduce:animate-none" />
            <div className="h-11 rounded-md bg-muted animate-pulse motion-reduce:animate-none" />
          </div>
        ) : conversations.length === 0 ? (
          <div className="p-4 text-center space-y-2.5">
            <p className="text-xs text-ink-muted">
              Chưa có hội thoại nào được lưu.
            </p>
            <Button
              variant="outline"
              size="sm"
              className="w-full"
              onClick={() => createMutation.mutate()}
              disabled={createMutation.isPending}
            >
              Bắt đầu trò chuyện
            </Button>
          </div>
        ) : (
          conversations.map(conv => {
            const isActive = conv.id === activeConversationId;
            return (
              <div
                key={conv.id}
                className={cn(
                  'group flex items-center justify-between gap-1 rounded-md border px-2.5 py-2 transition-colors',
                  isActive
                    ? 'bg-secondary/40 border-border font-bold'
                    : 'bg-surface border-transparent hover:bg-muted hover:border-border/40'
                )}
              >
                <button
                  type="button"
                  onClick={() => selectConversation(conv.id)}
                  className="flex-1 min-w-0 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded-sm"
                >
                  <p className="text-xs text-foreground truncate">{conv.title}</p>
                  <p className="text-[10px] text-ink-muted">
                    {formatMessageTime(conv.updatedAt)}
                  </p>
                </button>
                <button
                  type="button"
                  onClick={() => deleteMutation.mutate(conv.id)}
                  disabled={deleteMutation.isPending}
                  aria-label={`Xóa hội thoại ${conv.title}`}
                  className="p-1.5 rounded-sm text-ink-muted hover:text-destructive hover:bg-destructive/10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring shrink-0"
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            );
          })
        )}
      </div>
    </div>
  );

  return (
    <div className="w-full max-w-full min-w-0">
      {isServiceUnavailable && (
        <div
          role="alert"
          className="mb-4 p-3.5 rounded-md border-2 border-border bg-warning/20 flex flex-wrap items-center justify-between gap-3"
        >
          <div className="flex items-center gap-2 text-sm font-semibold text-foreground">
            <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span>Trợ lý đang tạm ngưng, vui lòng quay lại sau</span>
          </div>
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              capabilitiesQuery.refetch();
              conversationsQuery.refetch();
            }}
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Thử lại</span>
          </Button>
        </div>
      )}

      {bannerError && (
        <div
          role="alert"
          className="mb-4 p-3 rounded-md border border-border bg-muted flex items-center justify-between gap-2 text-xs font-semibold text-foreground"
        >
          <span>{bannerError}</span>
          <button
            type="button"
            onClick={() => setBannerError(null)}
            aria-label="Đóng thông báo"
            className="p-1 rounded-sm hover:bg-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-[280px_minmax(0,1fr)] gap-4 h-[calc(100dvh-9.5rem)] min-h-[460px] max-h-[820px]">
        {/* Desktop Left Column (>= 1024px) */}
        <aside
          aria-label="Danh sách hội thoại"
          className="hidden lg:flex flex-col bg-surface rounded-md border-2 border-border shadow-brutal-sm overflow-hidden"
        >
          {renderConversationSidebarContent()}
        </aside>

        {/* Right Chat Frame */}
        <section className="flex flex-col min-w-0 h-full bg-surface rounded-md border-2 border-border shadow-brutal-sm overflow-hidden">
          {/* Chat Top Bar */}
          <header className="px-3 sm:px-4 py-2.5 border-b border-border bg-background/60 flex items-center justify-between gap-2 shrink-0">
            <div className="flex items-center gap-2 min-w-0">
              {/* Mobile/Tablet Drawer Trigger (< 1024px) */}
              <Dialog.Root
                open={isMobileDrawerOpen}
                onOpenChange={setIsMobileDrawerOpen}
              >
                <Dialog.Trigger asChild>
                  <Button
                    variant="outline"
                    size="icon"
                    className="lg:hidden h-8 w-8 shrink-0"
                    aria-label="Mở danh sách hội thoại"
                  >
                    <Menu className="h-4 w-4" aria-hidden="true" />
                  </Button>
                </Dialog.Trigger>
                <Dialog.Portal>
                  <Dialog.Overlay className="fixed inset-0 z-40 bg-foreground/40" />
                  <Dialog.Content
                    aria-describedby={undefined}
                    className="fixed inset-y-0 left-0 z-50 w-[85vw] max-w-[300px] bg-surface border-r-2 border-border shadow-brutal flex flex-col focus:outline-none"
                  >
                    <div className="px-3 py-2.5 border-b border-border flex items-center justify-between">
                      <Dialog.Title className="text-sm font-bold text-foreground">
                        Danh sách hội thoại
                      </Dialog.Title>
                      <Dialog.Close asChild>
                        <Button
                          variant="ghost"
                          size="icon"
                          className="h-8 w-8"
                          aria-label="Đóng danh sách hội thoại"
                        >
                          <X className="h-4 w-4" aria-hidden="true" />
                        </Button>
                      </Dialog.Close>
                    </div>
                    <div className="flex-1 overflow-hidden">
                      {renderConversationSidebarContent()}
                    </div>
                  </Dialog.Content>
                </Dialog.Portal>
              </Dialog.Root>

              <div className="h-8 w-8 rounded-md bg-primary text-primary-foreground border border-border flex items-center justify-center shrink-0">
                <Bot className="h-4 w-4" aria-hidden="true" />
              </div>
              <div className="min-w-0">
                <h2 className="text-sm font-bold text-foreground truncate">
                  Trợ lý TOEIC
                </h2>
                <p className="text-[11px] text-ink-muted truncate">
                  Tra từ kho thẻ · Mẹo Part 1–7 · Gợi ý đề luyện
                </p>
              </div>
            </div>

            <Button
              variant="outline"
              size="sm"
              className="lg:hidden shrink-0"
              onClick={() => createMutation.mutate()}
              disabled={createMutation.isPending || sendMutation.isPending}
              aria-label="Hội thoại mới"
            >
              <MessageSquarePlus className="h-3.5 w-3.5" aria-hidden="true" />
              <span className="hidden sm:inline">Hội thoại mới</span>
            </Button>
          </header>

          {/* Messages Log */}
          <div
            ref={logContainerRef}
            onScroll={handleLogScroll}
            role="log"
            aria-live="polite"
            aria-label="Nội dung cuộc trò chuyện"
            className="flex-1 overflow-y-auto p-3 sm:p-4 space-y-4 min-w-0"
          >
            {activeConversationId && messagesQuery.isLoading ? (
              <div className="space-y-3" data-testid="messages-skeleton">
                <div className="h-12 w-2/3 rounded-md bg-muted animate-pulse motion-reduce:animate-none ml-auto" />
                <div className="h-20 w-3/4 rounded-md bg-muted animate-pulse motion-reduce:animate-none" />
              </div>
            ) : messages.length === 0 && !pendingText && !failedDraft ? (
              <div className="h-full flex flex-col items-center justify-center text-center px-2 py-6 max-w-lg mx-auto space-y-4">
                <div className="h-12 w-12 rounded-md bg-secondary/50 border-2 border-border flex items-center justify-center">
                  <Sparkles className="h-6 w-6 text-foreground" aria-hidden="true" />
                </div>
                <div className="space-y-1">
                  <h3 className="text-base font-bold text-foreground">
                    Xin chào! Mình là Trợ lý học tập TOEIC
                  </h3>
                  <p className="text-xs text-ink-muted leading-relaxed">
                    Hỏi mình nghĩa từ vựng trong kho thẻ đã xuất bản, chiến thuật làm bài
                    Part 1–7, hoặc tìm đề luyện tập phù hợp.
                  </p>
                </div>

                {!activeConversationId && conversations.length === 0 && (
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => createMutation.mutate()}
                    disabled={createMutation.isPending}
                  >
                    Bắt đầu trò chuyện
                  </Button>
                )}

                <div
                  className="flex flex-wrap items-center justify-center gap-2 pt-1"
                  aria-label="Câu hỏi gợi ý"
                >
                  {suggestionChips.map(chip => (
                    <button
                      key={chip}
                      type="button"
                      onClick={() => submitNewTurn(chip)}
                      disabled={sendMutation.isPending || isServiceUnavailable}
                      className="px-3 py-1.5 rounded-md text-xs font-semibold bg-background hover:bg-muted text-foreground border border-border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50"
                    >
                      {chip}
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              messages.map(msg => {
                const isUser = msg.role === 'USER';
                const isNeutralNotice =
                  msg.status === 'REFUSED' ||
                  msg.status === 'CLARIFICATION_REQUIRED';
                const isPartial = msg.status === 'PARTIAL';

                return (
                  <div
                    key={msg.id}
                    className={cn(
                      'flex flex-col max-w-[92%] sm:max-w-[82%]',
                      isUser ? 'ml-auto items-end' : 'mr-auto items-start'
                    )}
                  >
                    <div
                      className={cn(
                        'w-full rounded-md border px-3.5 py-2.5 break-words',
                        isUser
                          ? 'bg-primary text-primary-foreground border-border shadow-subtle'
                          : isNeutralNotice
                            ? 'bg-muted/70 text-foreground border-border'
                            : isPartial
                              ? 'bg-warning/15 text-foreground border-border'
                              : 'bg-background text-foreground border-border'
                      )}
                    >
                      {isUser ? (
                        <p className="text-sm whitespace-pre-wrap break-words">
                          {msg.content}
                        </p>
                      ) : (
                        <>
                          {msg.warnings && msg.warnings.length > 0 && (
                            <div className="mb-2 space-y-1">
                              {msg.warnings.map(w => (
                                <div
                                  key={w}
                                  className="flex items-start gap-1.5 text-xs font-semibold text-foreground bg-warning/30 border border-border/60 rounded-sm px-2 py-1"
                                >
                                  <AlertTriangle
                                    className="h-3.5 w-3.5 shrink-0 mt-0.5"
                                    aria-hidden="true"
                                  />
                                  <span>{formatChatWarning(w)}</span>
                                </div>
                              ))}
                            </div>
                          )}
                          <SafeMarkdown content={msg.content} />
                          <SourceChips sources={msg.sources} />
                        </>
                      )}
                    </div>
                    <span className="mt-1 text-[10px] text-ink-muted px-1">
                      {isUser ? 'Bạn' : 'Trợ lý TOEIC'} ·{' '}
                      {formatMessageTime(msg.createdAt)}
                    </span>
                  </div>
                );
              })
            )}

            {/* Optimistic in-flight user message + Typing Indicator (UI-08) */}
            {pendingText && (
              <>
                <div className="flex flex-col max-w-[92%] sm:max-w-[82%] ml-auto items-end">
                  <div className="rounded-md border border-border bg-primary text-primary-foreground px-3.5 py-2.5">
                    <p className="text-sm whitespace-pre-wrap break-words">
                      {pendingText}
                    </p>
                  </div>
                  <span className="mt-1 text-[10px] text-ink-muted px-1">
                    Đang gửi…
                  </span>
                </div>

                <div
                  data-testid="typing-indicator"
                  className="flex items-center gap-2 max-w-[80%] mr-auto rounded-md border border-border bg-background px-3.5 py-2.5 text-xs font-semibold text-ink-muted"
                >
                  <span
                    className="inline-block h-2 w-2 rounded-full bg-primary animate-pulse motion-reduce:animate-none"
                    aria-hidden="true"
                  />
                  <span>Trợ lý đang soạn…</span>
                </div>
              </>
            )}

            {/* Failed message kept in chat with safe idempotent Retry (UI-06, UI-07) */}
            {failedDraft && !pendingText && (
              <div className="flex flex-col max-w-[92%] sm:max-w-[82%] ml-auto items-end space-y-1.5">
                <div className="w-full rounded-md border-2 border-destructive bg-destructive/10 text-foreground px-3.5 py-2.5">
                  <p className="text-sm whitespace-pre-wrap break-words">
                    {failedDraft.message}
                  </p>
                  <div className="mt-2 pt-2 border-t border-destructive/30 flex flex-wrap items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-destructive">
                      {rateLimitCountdown > 0
                        ? `Bạn đang gửi quá nhanh, vui lòng thử lại sau ${rateLimitCountdown} giây`
                        : failedDraft.errorMessage}
                    </span>
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={handleRetryFailedTurn}
                      disabled={
                        sendMutation.isPending || rateLimitCountdown > 0
                      }
                    >
                      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>
                        {rateLimitCountdown > 0
                          ? `Thử lại (${rateLimitCountdown}s)`
                          : 'Thử lại'}
                      </span>
                    </Button>
                  </div>
                </div>
              </div>
            )}
          </div>

          {/* Fixed Bottom Input Bar (UI-01, UI-08, UI-09) */}
          <form
            onSubmit={e => {
              e.preventDefault();
              submitNewTurn(inputText);
            }}
            className="p-2.5 sm:p-3 border-t border-border bg-background/80 shrink-0"
          >
            <p
              id="chatbot-privacy-notice"
              role="status"
              className="mb-2 rounded-sm bg-warning/20 px-2 py-1 text-xs text-foreground"
            >
              {llmMode === 'fake'
                ? 'Chế độ thử nghiệm (không gửi nội dung chat ra ngoài).'
                : `${llmMode === 'gemini' ? 'Câu hỏi' : 'Khi dùng Gemini, câu hỏi'} và tối đa 4 tin nhắn gần nhất được gửi tới Google Gemini. Vui lòng tránh nhập thông tin cá nhân hoặc mật khẩu.`}
            </p>
            <div className="flex items-end gap-2">
              <div className="flex-1 min-w-0">
                <label htmlFor="chatbot-message-input" className="sr-only">
                  Nhập câu hỏi cho Trợ lý TOEIC
                </label>
                <textarea
                  id="chatbot-message-input"
                  aria-describedby="chatbot-privacy-notice"
                  ref={textareaRef}
                  rows={2}
                  maxLength={MAX_MESSAGE_CHARS}
                  value={inputText}
                  onChange={e => setInputText(e.target.value)}
                  onKeyDown={handleKeyDown}
                  placeholder="Nhập câu hỏi TOEIC (Enter để gửi, Shift+Enter xuống dòng)…"
                  className="w-full resize-none rounded-md border-[1.5px] border-border bg-surface px-3 py-2 text-sm text-foreground placeholder:text-ink-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                />
              </div>
              <Button
                type="submit"
                variant="primary"
                size="md"
                disabled={
                  sendMutation.isPending ||
                  !inputText.trim() ||
                  inputText.trim().length > MAX_MESSAGE_CHARS ||
                  rateLimitCountdown > 0
                }
                aria-label="Gửi tin nhắn"
                className="shrink-0"
              >
                <Send className="h-4 w-4" aria-hidden="true" />
                <span className="hidden sm:inline">Gửi</span>
              </Button>
            </div>
            <div className="mt-1 flex items-center justify-between text-[11px] text-ink-muted px-0.5">
              <span>Không giải hộ đáp án trắc nghiệm A/B/C/D</span>
              <span aria-live="off">
                {inputText.length} / {MAX_MESSAGE_CHARS}
              </span>
            </div>
          </form>
        </section>
      </div>
    </div>
  );
}
