import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  createTraceparent,
  generateSpanId,
  generateTraceId,
  isTraceparent,
  parseTraceparent
} from './trace-context';

const TRACE_ID = '4bf92f3577b34da6a3ce929d0e0e4736';
const SPAN_ID = '00f067aa0ba902b7';

describe('trace-context', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('genera trace-id de 32 hex y span-id de 16 hex', () => {
    expect(generateTraceId()).toMatch(/^[0-9a-f]{32}$/);
    expect(generateSpanId()).toMatch(/^[0-9a-f]{16}$/);
  });

  it('compone un traceparent muestreado por defecto', () => {
    const traceparent = createTraceparent(TRACE_ID, SPAN_ID);
    expect(traceparent).toBe(`00-${TRACE_ID}-${SPAN_ID}-01`);
  });

  it('marca no muestreado y regenera ids inválidos', () => {
    const traceparent = createTraceparent('invalido', 'corto', false);
    expect(traceparent).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-00$/);
  });

  it('normaliza a minúsculas el traceparent tenga mayúsculas', () => {
    const traceparent = createTraceparent(TRACE_ID.toUpperCase(), SPAN_ID.toUpperCase(), true);
    expect(traceparent).toBe(`00-${TRACE_ID}-${SPAN_ID}-01`);
  });

  it('usa Math.random cuando no hay crypto disponible', () => {
    vi.stubGlobal('crypto', undefined);
    expect(generateTraceId()).toMatch(/^[0-9a-f]{32}$/);
    expect(generateSpanId()).toMatch(/^[0-9a-f]{16}$/);
  });

  describe('parseTraceparent', () => {
    it('parsea un traceparent válido y detecta el flag de muestreo', () => {
      expect(parseTraceparent(`00-${TRACE_ID}-${SPAN_ID}-01`)).toEqual({
        version: '00',
        traceId: TRACE_ID,
        spanId: SPAN_ID,
        sampled: true,
        traceparent: `00-${TRACE_ID}-${SPAN_ID}-01`
      });
      expect(parseTraceparent(`00-${TRACE_ID}-${SPAN_ID}-00`)?.sampled).toBe(false);
    });

    it('devuelve null para valores ausentes o mal formados', () => {
      expect(parseTraceparent(undefined)).toBeNull();
      expect(parseTraceparent(null)).toBeNull();
      expect(parseTraceparent(42 as unknown as string)).toBeNull();
      expect(parseTraceparent('garbage')).toBeNull();
      expect(parseTraceparent('00-corto-${SPAN_ID}-01')).toBeNull();
    });

    it('tolera espacios alrededor del valor', () => {
      expect(parseTraceparent(`  00-${TRACE_ID}-${SPAN_ID}-01  `)?.traceId).toBe(TRACE_ID);
    });
  });

  describe('isTraceparent', () => {
    it('valida solo cadenas con formato W3C', () => {
      expect(isTraceparent(`00-${TRACE_ID}-${SPAN_ID}-01`)).toBe(true);
      expect(isTraceparent('nope')).toBe(false);
      expect(isTraceparent(false)).toBe(false);
    });
  });
});
