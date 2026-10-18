/**
 * Generación de identificadores UUID v4 para correlación e idempotencia.
 *
 * Se apoya en `crypto.randomUUID()` cuando el runtime lo expone (navegadores
 * modernos y Node 22) y degrada a `crypto.getRandomValues()` / `Math.random`
 * para entornos de test restringidos. Nunca usa APIs de red ni estado global.
 */

const UUID_V4_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const HEX_ALPHABET = '0123456789abcdef';

interface CryptoHost {
  readonly crypto?: Crypto;
}

function randomBytes(length: number): Uint8Array {
  const bytes = new Uint8Array(length);
  const globalCrypto = (globalThis as CryptoHost).crypto;

  if (typeof globalCrypto?.getRandomValues === 'function') {
    globalCrypto.getRandomValues(bytes);
    return bytes;
  }

  for (let index = 0; index < bytes.length; index += 1) {
    bytes[index] = Math.floor(Math.random() * 256);
  }
  return bytes;
}

function formatUuid(bytes: Uint8Array): string {
  let result = '';
  for (let index = 0; index < 16; index += 1) {
    const value = bytes[index] ?? 0;
    result += HEX_ALPHABET[value >> 4] ?? '0';
    result += HEX_ALPHABET[value & 0x0f] ?? '0';
    if (index === 3 || index === 5 || index === 7 || index === 9) {
      result += '-';
    }
  }
  return result;
}

/**
 * Devuelve un UUID v4 nuevo. El valor es único por invocación y cumple el
 * formato canónico RFC 4122 versión 4.
 */
export function generateUuidV4(): string {
  const globalCrypto = (globalThis as CryptoHost).crypto;
  if (typeof globalCrypto?.randomUUID === 'function') {
    return globalCrypto.randomUUID();
  }

  const bytes = randomBytes(16);
  const versionByte = bytes[6] ?? 0;
  const variantByte = bytes[8] ?? 0;
  bytes[6] = (versionByte & 0x0f) | 0x40;
  bytes[8] = (variantByte & 0x3f) | 0x80;
  return formatUuid(bytes);
}

/** Verifica que un valor sea un UUID v4 canónico. */
export function isUuidV4(value: unknown): value is string {
  return typeof value === 'string' && UUID_V4_PATTERN.test(value);
}
