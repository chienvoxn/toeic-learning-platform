export class ApiError extends Error {
  public status: number;
  public details?: unknown;
  public code?: string;

  constructor(status: number, message: string, details?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.details = details;
    if (
      typeof details === 'object' &&
      details !== null &&
      'code' in details &&
      typeof (details as { code: unknown }).code === 'string'
    ) {
      this.code = (details as { code: string }).code;
    }
  }

  isUnauthorized(): boolean {
    return this.status === 401;
  }

  isForbidden(): boolean {
    return this.status === 403;
  }

  isNotFound(): boolean {
    return this.status === 404;
  }

  isConflict(): boolean {
    return this.status === 409;
  }

  isQuotaExceeded(): boolean {
    return this.status === 429;
  }
}

export function getApiErrorCode(error: unknown): string | undefined {
  if (!(error instanceof ApiError)) return undefined;
  if (typeof error.code === 'string' && error.code.length > 0) {
    return error.code;
  }
  if (
    typeof error.details === 'object' &&
    error.details !== null &&
    'code' in error.details &&
    typeof (error.details as { code: unknown }).code === 'string'
  ) {
    return (error.details as { code: string }).code;
  }
  return undefined;
}
