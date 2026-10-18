import type { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import { createTraceparent, generateSpanId, generateTraceId, parseTraceparent } from '../util/trace-context';
import { generateUuidV4 } from '../util/uuid';

export const REQUEST_ID_HEADER = 'X-Request-Id';
export const TRACEPARENT_HEADER = 'traceparent';

/**
 * Adjunta correlación a **toda** request saliente (LIVE y MOCK).
 *
 * - `X-Request-Id`: UUID v4 por request. Si la request ya trae uno (p.ej. en un
 *   reintento del mismo envío) se preserva para mantener la correlación.
 * - `traceparent`: W3C Trace Context. Se conserva un `traceId` por sesión de
 *   navegación en el `WorkbenchContextStore` y se genera un `spanId` nuevo por
 *   request. Si la request ya trae un `traceparent` válido, se propaga tal cual.
 */
export const requestContextInterceptor: HttpInterceptorFn = (req, next) => {
  const store = inject(WorkbenchContextStore);

  const requestId = req.headers.get(REQUEST_ID_HEADER) ?? generateUuidV4();

  const incomingTraceparent = req.headers.get(TRACEPARENT_HEADER);
  const parsed = parseTraceparent(incomingTraceparent);
  const traceId = store.traceId() ?? parsed?.traceId ?? generateTraceId();
  if (store.traceId() !== traceId) {
    store.setTraceId(traceId);
  }
  const traceparent =
    parsed !== null ? parsed.traceparent : createTraceparent(traceId, generateSpanId(), true);

  return next(
    req.clone({
      setHeaders: {
        [REQUEST_ID_HEADER]: requestId,
        [TRACEPARENT_HEADER]: traceparent
      }
    })
  );
};
