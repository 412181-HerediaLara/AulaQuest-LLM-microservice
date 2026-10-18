/**
 * Utilidades W3C Trace Context (https://www.w3.org/TR/trace-context/).
 *
 * El Workbench mantiene un `traceId` por sesión de navegación y genera un
 * `spanId` nuevo por request. `requestContextInterceptor` compone el header
 * `traceparent` con este formato:
 *
 *   version "-" trace-id "-" parent-id "-" trace-flags
 *   `00-<32hex>-<16hex>-01`
 */

const VERSION = '00';
const SAMPLED_FLAG = '01';
const NOT_SAMPLED_FLAG = '00';

const TRACE_ID_PATTERN = /^[0-9a-f]{32}$/i;
const SPAN_ID_PATTERN = /^[0-9a-f]{16}$/i;
const TRACEPARENT_PATTERN = /^([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$/i;

const HEX_ALPHABET = '0123456789abcdef';

interface CryptoHost {
  readonly crypto?: Crypto;
}

function randomHex(byteLength: number): string {
  const bytes = new Uint8Array(byteLength);
  const globalCrypto = (globalThis as CryptoHost).crypto;

  if (typeof globalCrypto?.getRandomValues === 'function') {
    globalCrypto.getRandomValues(bytes);
  } else {
    for (let index = 0; index < bytes.length; index += 1) {
      bytes[index] = Math.floor(Math.random() * 256);
    }
  }

  let result = '';
  for (let index = 0; index < bytes.length; index += 1) {
    const value = bytes[index] ?? 0;
    result += HEX_ALPHABET[value >> 4] ?? '0';
    result += HEX_ALPHABET[value & 0x0f] ?? '0';
  }
  return result;
}

/** Genera un `trace-id` de 32 dígitos hexadecimales (16 bytes). */
export function generateTraceId(): string {
  return randomHex(16);
}

/** Genera un `span-id` de 16 dígitos hexadecimales (8 bytes). */
export function generateSpanId(): string {
  return randomHex(8);
}

/**
 * Compone un header `traceparent` válido.
 *
 * Si no se proveen `traceId`/`spanId` se generan nuevos. `sampled` controla el
 * trace-flag (`01` muestreado, `00` no muestreado).
 */
export function createTraceparent(
  traceId: string = generateTraceId(),
  spanId: string = generateSpanId(),
  sampled = true
): string {
  const safeTraceId = TRACE_ID_PATTERN.test(traceId) ? traceId.toLowerCase() : generateTraceId();
  const safeSpanId = SPAN_ID_PATTERN.test(spanId) ? spanId.toLowerCase() : generateSpanId();
  const flags = sampled ? SAMPLED_FLAG : NOT_SAMPLED_FLAG;
  return `${VERSION}-${safeTraceId}-${safeSpanId}-${flags}`;
}

/** Resultado de parsear un `traceparent`. */
export interface ParsedTraceparent {
  readonly version: string;
  readonly traceId: string;
  readonly spanId: string;
  readonly sampled: boolean;
  readonly traceparent: string;
}

/**
 * Parsea un `traceparent`. Devuelve `null` cuando el valor falta o no cumple el
 * formato W3C, para que el caller decida regenerarlo en lugar de propagarlo.
 */
export function parseTraceparent(value: string | null | undefined): ParsedTraceparent | null {
  if (typeof value !== 'string') {
    return null;
  }
  const match = TRACEPARENT_PATTERN.exec(value.trim());
  if (match === null) {
    return null;
  }
  const version = match[1] ?? VERSION;
  const traceId = match[2] ?? '';
  const spanId = match[3] ?? '';
  const flag = match[4] ?? NOT_SAMPLED_FLAG;
  return {
    version,
    traceId: traceId.toLowerCase(),
    spanId: spanId.toLowerCase(),
    sampled: (parseInt(flag, 16) & 0x01) === 1,
    traceparent: value.trim().toLowerCase()
  };
}

/** Predicado de tipo sobre `traceparent` bien formado. */
export function isTraceparent(value: unknown): value is string {
  return typeof value === 'string' && TRACEPARENT_PATTERN.test(value.trim());
}
