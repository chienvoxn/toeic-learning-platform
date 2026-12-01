export type MediaStatusValue =
  | 'RESERVED'
  | 'UPLOADING'
  | 'READY'
  | 'REJECTED'
  | 'EXPIRED'
  | 'DELETED';

export type MediaQuotaTier = 'LEARNER' | 'TEACHER';

export interface MediaQuotaLimits {
  maxVideos: number;
  maxFileBytes: number;
  maxTotalBytes: number;
}

export interface MediaQuotaUsage {
  videoCount: number;
  usedBytes: number;
}

export interface MediaQuota {
  tier: MediaQuotaTier;
  limits: MediaQuotaLimits;
  usage: MediaQuotaUsage;
}

export interface ReservationQuota {
  tier: MediaQuotaTier;
  videoCount: number;
  maxVideos: number;
  usedBytes: number;
  maxTotalBytes: number;
  maxFileBytes: number;
}

export interface ReserveUploadRequest {
  fileName: string;
  sizeBytes: number;
  contentType: string;
}

export interface UploadReservation {
  mediaId: string;
  status: MediaStatusValue;
  uploadUrl: string;
  maxBytes: number;
  expiresAt: string;
  quota: ReservationQuota;
}

export interface MediaStatus {
  mediaId: string;
  status: MediaStatusValue;
  sizeBytes: number | null;
  faststart: boolean | null;
  originalName: string;
  rejectReason: string | null;
  createdAt: string;
  expiresAt: string;
}

export type UploadWarning = 'NOT_FASTSTART' | string;

export interface MediaUploadResult {
  mediaId: string;
  status: MediaStatusValue;
  sizeBytes: number;
  faststart: boolean;
  warnings: UploadWarning[];
}

export interface MediaItem {
  mediaId: string;
  status: MediaStatusValue;
  sizeBytes: number | null;
  createdAt: string;
  attachedLessonId: string | null;
}

export interface PageResult<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

export type LessonScope = 'PRIVATE' | 'CATALOG';

export type LessonStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED' | 'TAKEN_DOWN' | 'DELETED';

export type LessonSourceType = 'UPLOAD' | 'YOUTUBE';

export type LessonTopic =
  | 'BUSINESS'
  | 'TRAVEL'
  | 'OFFICE'
  | 'DAILY_LIFE'
  | 'TECHNOLOGY'
  | 'HEALTH'
  | 'EDUCATION'
  | 'OTHER';

export type LessonLevel = 'BEGINNER' | 'INTERMEDIATE' | 'ADVANCED';

export type YoutubeEmbedReason =
  | 'MADE_FOR_KIDS'
  | 'NOT_EMBEDDABLE'
  | 'UNAVAILABLE'
  | 'STATUS_UNKNOWN';

export interface LessonMediaView {
  mediaId: string;
  sizeBytes: number | null;
  faststart: boolean | null;
}

export interface LessonSourceView {
  type: LessonSourceType;
  media?: LessonMediaView | null;
  youtubeVideoId?: string | null;
  embed?: boolean | null;
  reason?: YoutubeEmbedReason | null;
}

export interface LessonTranscriptMeta {
  available: boolean;
  segmentCount: number;
}

export interface LessonDetail {
  id: string;
  scope: LessonScope;
  status: LessonStatus;
  title: string;
  description: string | null;
  topic: LessonTopic | string | null;
  level: LessonLevel | string | null;
  source: LessonSourceView;
  transcript: LessonTranscriptMeta;
  exercises?: { available: boolean; questionCount: number };
  linkedQuiz: string | null;
  isOwner: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
  publishedAt: string | null;
}

export interface LessonSummary {
  id: string;
  title: string;
  scope: LessonScope;
  status: LessonStatus;
  sourceType: LessonSourceType;
  topic: LessonTopic | string | null;
  level: LessonLevel | string | null;
  updatedAt: string;
}

export interface CatalogEntry {
  id: string;
  title: string;
  description: string | null;
  topic: LessonTopic;
  level: LessonLevel;
  source: { type: LessonSourceType };
  publishedAt: string;
  hasTranscript: boolean;
  hasLinkedQuiz: boolean;
  hasExercises?: boolean;
}

export interface CatalogLessonDetail extends Omit<LessonDetail, 'scope' | 'linkedQuiz'> {
  scope: 'CATALOG';
  linkedQuiz: { quizId: string; title: string; part: number } | null;
}

export interface CreateLessonRequest {
  scope: LessonScope;
  title: string;
  description?: string | null;
  topic?: LessonTopic | string | null;
  level?: LessonLevel | string | null;
  sourceType: LessonSourceType;
  mediaId?: string | null;
  youtubeUrl?: string | null;
  rightsConfirmed: boolean;
}

export interface UpdateLessonRequest {
  version: number;
  title: string;
  description?: string | null;
  topic?: LessonTopic | string | null;
  level?: LessonLevel | string | null;
  mediaId?: string | null;
  youtubeUrl?: string | null;
  linkedQuizId?: string | null;
}

export interface TranscriptSegment {
  startMs: number;
  endMs: number;
  text: string;
}

export interface LessonTranscript {
  version: number;
  segments: TranscriptSegment[];
}

export interface PutTranscriptRequest {
  version: number;
  segments: TranscriptSegment[];
}

export interface PlaybackStream {
  url: string;
  credential: 'COOKIE' | 'URL_TOKEN' | string;
  expiresAt: string;
  renewAfter: string;
}

export interface YoutubePlayback {
  videoId: string;
  embed: boolean;
  reason?: YoutubeEmbedReason | null;
  watchUrl: string;
}

export interface UploadPlaybackResponse {
  sourceType: 'UPLOAD';
  stream: PlaybackStream;
}

export interface YoutubePlaybackResponse {
  sourceType: 'YOUTUBE';
  youtube: YoutubePlayback;
}

export type PlaybackResponse = UploadPlaybackResponse | YoutubePlaybackResponse;

export interface ListeningProgress {
  lessonId: string;
  lastPositionMs: number;
  maxPositionMs: number;
  completed: boolean;
  playbackRate: number;
  updatedAt: string;
}

export interface PutListeningProgressRequest {
  lastPositionMs: number;
  maxPositionMs: number;
  playbackRate: number;
  ended?: boolean;
}

export interface ListeningNote {
  noteId: string;
  lessonId: string;
  positionMs: number | null;
  body: string;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface CreateListeningNoteRequest {
  positionMs?: number | null;
  body: string;
}

export interface UpdateListeningNoteRequest {
  version: number;
  positionMs?: number | null;
  body: string;
}

export interface ListeningErrorBody {
  code: string;
  message: string;
  details?: Record<string, unknown> | null;
}

export type TakedownReasonCode = 'COPYRIGHT' | 'ABUSE' | 'ILLEGAL' | 'OTHER';

export interface AdminLessonSourceSummary {
  type: LessonSourceType;
}

export interface AdminLessonItem {
  id: string;
  scope: LessonScope;
  status: LessonStatus;
  title: string;
  description: string | null;
  topic: LessonTopic;
  level: LessonLevel;
  source: AdminLessonSourceSummary;
  sizeBytes: number | null;
  ownerUserId: string;
  version: number;
  createdAt: string;
  updatedAt: string;
  publishedAt: string | null;
}

export interface AdminLessonPage {
  items: AdminLessonItem[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface AdminListLessonsParams {
  scope?: LessonScope;
  status?: LessonStatus;
  ownerId?: string;
  q?: string;
  page?: number;
}

export interface AdminTakedownRequest {
  version: number;
  reasonCode: TakedownReasonCode;
  note?: string;
}

export interface QuotaOverrides {
  maxVideos: number | null;
  maxFileBytes: number | null;
  maxTotalBytes: number | null;
}

export interface EffectiveLimits {
  LEARNER: MediaQuotaLimits;
  TEACHER: MediaQuotaLimits;
}

export interface UserUsageResponse {
  userId: string;
  usage: MediaQuotaUsage;
  overrides: QuotaOverrides;
  effectiveLimits: EffectiveLimits;
}

export interface UpdateUserQuotaRequest {
  maxVideos?: number | null;
  maxFileBytes?: number | null;
  maxTotalBytes?: number | null;
}

export interface AdminStorageResponse {
  usedBytes: number;
  capBytes: number;
  diskFreeBytes: number;
}
