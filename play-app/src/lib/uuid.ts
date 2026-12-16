import * as Crypto from 'expo-crypto';

/**
 * Generates a cryptographically secure UUID v4 using expo-crypto.
 */
export function generateUuidV4(): string {
  return Crypto.randomUUID();
}
