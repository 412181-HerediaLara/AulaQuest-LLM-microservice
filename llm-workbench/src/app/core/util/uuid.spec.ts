import { afterEach, describe, expect, it, vi } from 'vitest';

import { generateUuidV4, isUuidV4 } from './uuid';

describe('generateUuidV4', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('creates distinct canonical UUID v4 values', () => {
    const first = generateUuidV4();
    const second = generateUuidV4();

    expect(isUuidV4(first)).toBe(true);
    expect(isUuidV4(second)).toBe(true);
    expect(second).not.toBe(first);
  });

  it('falls back to getRandomValues when randomUUID is unavailable', () => {
    vi.stubGlobal('crypto', {
      getRandomValues: (bytes: Uint8Array) => bytes.fill(7)
    });

    expect(isUuidV4(generateUuidV4())).toBe(true);
  });

  it('cae a Math.random cuando no hay crypto ni getRandomValues', () => {
    vi.stubGlobal('crypto', undefined);
    expect(isUuidV4(generateUuidV4())).toBe(true);

    vi.stubGlobal('crypto', {});
    const value = generateUuidV4();
    expect(isUuidV4(value)).toBe(true);
    expect(value.charAt(14)).toBe('4');
    expect(['8', '9', 'a', 'b']).toContain(value.charAt(19).toLowerCase());
  });

  it('isUuidV4 rechaza valores que no son el formato canónico', () => {
    expect(isUuidV4(null)).toBe(false);
    expect(isUuidV4(42)).toBe(false);
    expect(isUuidV4('no-es-uuid')).toBe(false);
    expect(isUuidV4('12345678-1234-1234-1234-123456789012')).toBe(false);
    expect(isUuidV4('12345678-1234-4234-8234-123456789012')).toBe(true);
  });
});
