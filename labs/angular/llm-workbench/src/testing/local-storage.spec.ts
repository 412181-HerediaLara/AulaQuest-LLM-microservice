import { afterEach, describe, expect, it } from 'vitest';

import { installLocalStorage } from './local-storage';

const originalDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');

afterEach(() => {
  if (originalDescriptor) {
    Object.defineProperty(globalThis, 'localStorage', originalDescriptor);
  } else {
    delete (globalThis as { localStorage?: unknown }).localStorage;
  }
});

describe('installLocalStorage', () => {
  it('instala un storage navegable-compatible cuando no existe localStorage', () => {
    delete (globalThis as { localStorage?: unknown }).localStorage;

    installLocalStorage();

    const storage = globalThis.localStorage;
    expect(storage.getItem('missing')).toBeNull();
    storage.setItem('a', '1');
    storage.setItem('b', '2');
    expect(storage.length).toBe(2);
    expect(storage.getItem('a')).toBe('1');
    expect(storage.key(0)).toBe('a');
    expect(storage.key(99)).toBeNull();
    storage.removeItem('a');
    expect(storage.length).toBe(1);
    storage.clear();
    expect(storage.length).toBe(0);
  });

  it('no reemplaza un localStorage ya presente', () => {
    const existing = { marker: true } as unknown as Storage;
    Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: existing });

    installLocalStorage();

    expect(globalThis.localStorage).toBe(existing);
  });
});
