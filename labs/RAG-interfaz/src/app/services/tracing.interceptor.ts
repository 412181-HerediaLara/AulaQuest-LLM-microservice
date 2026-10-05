import { HttpEvent, HttpHandlerFn, HttpRequest } from '@angular/common/http';
import { Observable } from 'rxjs';

/**
 * Propaga trazabilidad W3C en cada llamada al backend:
 * - `X-Request-Id`: idempotente por request (UUID v4 generado acá).
 * - `traceparent`: se reenvía tal cual si ya viene en el flujo del navegador;
 *   el API Gateway/backend lo valida o genera su raíz (W3C Trace Context).
 */
export function tracingInterceptor(
  request: HttpRequest<unknown>,
  next: HttpHandlerFn,
): Observable<HttpEvent<unknown>> {
  const headers = request.headers
    .set('X-Request-Id', crypto.randomUUID())
    .set('traceparent', document.traceparent ?? '00-00000000000000000000000000000000-0000000000000000-01');

  return next(request.clone({ headers }));
}

declare global {
  interface Document {
    /** Traceparent opcional inyectado por el shell del monolito compartido. */
    traceparent?: string;
  }
}
