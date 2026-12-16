export interface LoginRequest {
  email: string;
  password: string;
}

export interface LoginResponse {
  accessToken: string;
  tokenType?: string;
  user?: {
    id: string;
    email: string;
    fullName?: string;
    role?: string;
  };
}

export interface GameBadgeDto {
  code: string;
  awardedAt: string;
}

/**
 * Contract: G0 §2.6 GET /api/v1/interactions/game/me
 */
export interface GameMeResponse {
  totalXp: number;
  level: number;
  xpIntoLevel: number;
  xpForNextLevel: number;
  currentStreak: number;
  longestStreak: number;
  todayXp: number;
  dailyGoalXp: number;
  goalCompletedToday: boolean;
  badges: GameBadgeDto[];
}

export interface ApiErrorPayload {
  code: string;
  message: string;
  details?: unknown;
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details?: unknown;

  constructor(status: number, payload: ApiErrorPayload) {
    super(payload.message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = payload.code;
    this.details = payload.details;
  }
}
