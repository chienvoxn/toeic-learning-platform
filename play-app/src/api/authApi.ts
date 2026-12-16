import { apiRequest } from './client';
import { LoginRequest, LoginResponse } from './types';

export interface RegisterRequest {
  email: string;
  displayName: string;
  password: string;
}

export function loginWithPassword(payload: LoginRequest): Promise<LoginResponse> {
  return apiRequest<LoginResponse>('/ms/v1/identity/login', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function registerWithPassword(payload: RegisterRequest): Promise<Partial<LoginResponse>> {
  return apiRequest<Partial<LoginResponse>>('/ms/v1/identity/register', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}
