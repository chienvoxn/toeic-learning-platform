import { Platform } from 'react-native';
import * as SecureStore from 'expo-secure-store';

/**
 * Shared key with `frontend/src/lib/api-client.ts` (`toeic_auth_token`).
 * On web, using `sessionStorage` + in-memory cache allows `/play/` to share
 * the login session with the main React web app on the same origin.
 * On native, `expo-secure-store` is used for encrypted key-value storage.
 */
const AUTH_TOKEN_KEY = 'toeic_auth_token';

let inMemoryToken: string | null = null;

export async function getStoredToken(): Promise<string | null> {
  if (inMemoryToken) {
    return inMemoryToken;
  }

  if (Platform.OS === 'web') {
    try {
      const stored =
        typeof window !== 'undefined'
          ? window.sessionStorage.getItem(AUTH_TOKEN_KEY)
          : null;
      if (stored) {
        inMemoryToken = stored;
        return stored;
      }
    } catch {
      // sessionStorage may be unavailable in restricted contexts
    }
    return null;
  }

  try {
    const stored = await SecureStore.getItemAsync(AUTH_TOKEN_KEY);
    if (stored) {
      inMemoryToken = stored;
      return stored;
    }
  } catch {
    // SecureStore unavailable
  }
  return null;
}

export async function setStoredToken(token: string | null): Promise<void> {
  inMemoryToken = token;

  if (Platform.OS === 'web') {
    try {
      if (typeof window !== 'undefined') {
        if (token) {
          window.sessionStorage.setItem(AUTH_TOKEN_KEY, token);
        } else {
          window.sessionStorage.removeItem(AUTH_TOKEN_KEY);
        }
      }
    } catch {
      // Fallback to in-memory only
    }
    return;
  }

  try {
    if (token) {
      await SecureStore.setItemAsync(AUTH_TOKEN_KEY, token);
    } else {
      await SecureStore.deleteItemAsync(AUTH_TOKEN_KEY);
    }
  } catch {
    // Fallback to in-memory only
  }
}
