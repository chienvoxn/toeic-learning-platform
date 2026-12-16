import { apiRequest } from './client';
import { GameMeResponse } from './types';

export function fetchGameMe(): Promise<GameMeResponse> {
  return apiRequest<GameMeResponse>('/api/v1/interactions/game/me', {
    method: 'GET',
  });
}
