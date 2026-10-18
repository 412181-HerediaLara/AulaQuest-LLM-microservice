import { describe, expect, it } from 'vitest';

import { DateEsPipe } from './date-es.pipe';

describe('DateEsPipe', () => {
  const pipe = new DateEsPipe();

  it('devuelve cadena vacía para valores ausentes o vacíos', () => {
    expect(pipe.transform(null)).toBe('');
    expect(pipe.transform(undefined)).toBe('');
    expect(pipe.transform('')).toBe('');
  });

  it('formatea una fecha ISO con el locale es-AR y las opciones por defecto', () => {
    const iso = '2026-10-14T15:30:00.000Z';
    const expected = new Intl.DateTimeFormat('es-AR', {
      dateStyle: 'medium',
      timeStyle: 'short'
    }).format(new Date(iso));

    const result = pipe.transform(iso);

    expect(result).toBe(expected);
    expect(result).toContain('2026');
  });

  it('respeta las opciones personalizadas de formato', () => {
    const date = new Date('2026-03-05T08:00:00');

    expect(pipe.transform(date, { year: 'numeric', month: '2-digit' })).toBe(
      new Intl.DateTimeFormat('es-AR', { year: 'numeric', month: '2-digit' }).format(date)
    );
  });

  it('acepta un timestamp numérico', () => {
    const timestamp = Date.UTC(2026, 0, 2, 12, 0, 0);
    const expected = new Intl.DateTimeFormat('es-AR', {
      dateStyle: 'medium',
      timeStyle: 'short'
    }).format(new Date(timestamp));

    expect(pipe.transform(timestamp)).toBe(expected);
  });

  it('devuelve cadena vacía cuando la fecha es inválida', () => {
    expect(pipe.transform('no-es-una-fecha')).toBe('');
  });
});
