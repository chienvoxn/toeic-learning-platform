import { apiRequest } from './client';
import { LoginRequest, LoginResponse } from './types';

export function loginWithPassword(payload: LoginRequest): Promise<LoginResponse> {
  return apiRequest<LoginResponse>('/ms/v1/identity/login', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}
