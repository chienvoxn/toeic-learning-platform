import * as Crypto from 'expo-crypto';

function formatUuidV4(bytes: Uint8Array): string {
  const b = new Uint8Array(bytes);
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;

  const hex = Array.from(b, (byte) => byte.toString(16).padStart(2, '0')).join(
    ''
  );
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
}

/**
 * Generates a cryptographically secure UUID v4 using expo-crypto,
 * falling back to Web Crypto `getRandomValues` (works in non-HTTPS LAN contexts).
 */
export function generateUuidV4(): string {
  if (typeof Crypto.randomUUID === 'function') {
    try {
      return Crypto.randomUUID();
    } catch {
      // Fall through to getRandomValues if randomUUID is unavailable
    }
  }

  const webCrypto = globalThis.crypto;
  if (webCrypto && typeof webCrypto.getRandomValues === 'function') {
    const bytes = new Uint8Array(16);
    webCrypto.getRandomValues(bytes);
    return formatUuidV4(bytes);
  }

  throw new Error('Không có nguồn tạo UUID ngẫu nhiên an toàn.');
}
