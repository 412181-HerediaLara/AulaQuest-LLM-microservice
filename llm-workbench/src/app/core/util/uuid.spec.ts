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
});
