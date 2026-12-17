import { getAuthToken } from '@/lib/api-client';
import { ApiError } from '@/types/api';

export type ChatSourceType = 'VOCABULARY' | 'KNOWLEDGE' | 'CATALOG';

export type ChatAnswerStatus =
  | 'ANSWERED'
  | 'PARTIAL'
  | 'CLARIFICATION_REQUIRED'
  | 'REFUSED';

export type ChatWarningCode =
  | 'SOURCE_UNAVAILABLE'
  | 'CITATION_REMOVED'
  | 'FEATURE_DISABLED'
  | 'LEARNER_ONLY';

export interface ChatSourceRef {
  type: ChatSourceType;
  refId: string;
  label: string;
  deckId?: string | null;
}

export interface ChatConversation {
  id: string;
  title: string;
  createdAt: string;
  updatedAt: string;
}

export interface ChatConversationListResponse {
  items: ChatConversation[];
  nextCursor: string | null;
}

export interface ChatMessageItem {
  id: string;
  turnId: string;
  role: 'USER' | 'ASSISTANT';
  content: string;
  status?: ChatAnswerStatus | null;
  intent?: string | null;
  sources: ChatSourceRef[];
  warnings: string[];
  createdAt: string;
}

export interface ChatMessageListResponse {
  items: ChatMessageItem[];
  nextCursor: string | null;
}

export interface SendChatMessagePayload {
  clientMessageId: string;
  message: string;
}

export interface SendChatMessageResponse {
  turnId: string;
  messageId: string;
  status: ChatAnswerStatus;
  intent: string;
  answer: string;
  sources: ChatSourceRef[];
  warnings: string[];
}

export interface ChatCapabilities {
  vocabulary: boolean;
  tips: boolean;
  practice: boolean;
  llmMode: string;
}

export class ChatbotApiError extends ApiError {
  public retryAfterSeconds?: number;
  public requestId?: string;

  constructor(
    status: number,
    message: string,
    details?: unknown,
    retryAfterSeconds?: number
  ) {
    super(status, message, details);
    this.name = 'ChatbotApiError';
    this.retryAfterSeconds = retryAfterSeconds;
    if (
      typeof details === 'object' &&
      details !== null &&
      'requestId' in details &&
      typeof (details as { requestId: unknown }).requestId === 'string'
    ) {
      this.requestId = (details as { requestId: string }).requestId;
    }
  }
}

const CHATBOT_BASE = '/ms/v1/chatbot';
const CHATBOT_WRITE_TIMEOUT_MS = 95_000;

async function chatbotFetch<T>(
  path: string,
  options: RequestInit = {}
): Promise<T> {
  const headers = new Headers(options.headers || {});
  if (!headers.has('Content-Type') && options.body !== undefined) {
    headers.set('Content-Type', 'application/json');
  }

  const token = getAuthToken();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  let response: Response;
  try {
    response = await fetch(`${CHATBOT_BASE}${path}`, {
      ...options,
      headers,
    });
  } catch (err) {
    if (options.signal?.aborted) {
      throw new ChatbotApiError(504, 'Chatbot request timed out');
    }
    throw new ChatbotApiError(
      0,
      err instanceof Error ? err.message : 'Lỗi kết nối mạng'
    );
  }

  if (!response.ok) {
    let errorData: unknown = null;
    let message = `Lỗi yêu cầu (${response.status})`;
    const retryHeader = response.headers.get('retry-after');
    const parsedRetry = retryHeader ? Number.parseInt(retryHeader, 10) : NaN;
    const retryAfterSeconds =
      Number.isFinite(parsedRetry) && parsedRetry > 0 ? parsedRetry : undefined;

    try {
      const ct = response.headers.get('content-type') || '';
      if (ct.includes('application/json')) {
        errorData = await response.json();
        if (
          typeof errorData === 'object' &&
          errorData !== null &&
          'message' in errorData &&
          typeof (errorData as { message: unknown }).message === 'string'
        ) {
          message = (errorData as { message: string }).message;
        }
      } else {
        const text = await response.text();
        if (text) message = text;
      }
    } catch {
      // ignore body parse failure
    }

    throw new ChatbotApiError(
      response.status,
      message,
      errorData,
      retryAfterSeconds
    );
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}

export function getChatCapabilities(): Promise<ChatCapabilities> {
  return chatbotFetch<ChatCapabilities>('/capabilities');
}

export function listChatConversations(
  cursor?: string | null,
  limit = 20
): Promise<ChatConversationListResponse> {
  const params = new URLSearchParams({ limit: String(limit) });
  if (cursor) params.set('cursor', cursor);
  return chatbotFetch<ChatConversationListResponse>(
    `/conversations?${params.toString()}`
  );
}

export function createChatConversation(
  title?: string
): Promise<ChatConversation> {
  return chatbotFetch<ChatConversation>('/conversations', {
    method: 'POST',
    body: JSON.stringify(title ? { title } : {}),
    signal: AbortSignal.timeout(CHATBOT_WRITE_TIMEOUT_MS),
  });
}

export function listChatMessages(
  conversationId: string,
  cursor?: string | null,
  limit = 50
): Promise<ChatMessageListResponse> {
  const params = new URLSearchParams({ limit: String(limit) });
  if (cursor) params.set('cursor', cursor);
  return chatbotFetch<ChatMessageListResponse>(
    `/conversations/${encodeURIComponent(conversationId)}/messages?${params.toString()}`
  );
}

export function sendChatMessage(
  conversationId: string,
  payload: SendChatMessagePayload
): Promise<SendChatMessageResponse> {
  return chatbotFetch<SendChatMessageResponse>(
    `/conversations/${encodeURIComponent(conversationId)}/messages`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(CHATBOT_WRITE_TIMEOUT_MS),
    }
  );
}

export function deleteChatConversation(conversationId: string): Promise<void> {
  return chatbotFetch<void>(
    `/conversations/${encodeURIComponent(conversationId)}`,
    {
      method: 'DELETE',
    }
  );
}
