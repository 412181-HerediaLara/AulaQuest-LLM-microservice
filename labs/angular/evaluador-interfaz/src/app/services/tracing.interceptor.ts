import { HttpEvent, HttpHandlerFn, HttpRequest } from '@angular/common/http';
import { Observable } from 'rxjs';

/**
 * Propaga trazabilidad W3C y correlación en cada llamada al API Gateway / llm-service:
 * - `X-Request-Id`: identificador único por solicitud (UUID v4 generado acá).
 * - `traceparent`: se reenvía si ya viene inyectado en el shell o se genera conforme a W3C Trace Context.
 */
export function tracingInterceptor(
  request: HttpRequest<unknown>,
  next: HttpHandlerFn,
): Observable<HttpEvent<unknown>> {
  let headers = request.headers.set('X-Request-Id', crypto.randomUUID());
  const parent = document.traceparent;
  if (parent) {
    headers = headers.set('traceparent', parent);
  } else {
    // Genera traceparent W3C estándar (versión 00, trace-id 16 bytes, span-id 8 bytes, flags 01)
    const traceId = generateRandomHex(16);
    const spanId = generateRandomHex(8);
    headers = headers.set('traceparent', `00-${traceId}-${spanId}-01`);
  }

  return next(request.clone({ headers }));
}

function generateRandomHex(bytes: number): string {
  const buffer = new Uint8Array(bytes);
  crypto.getRandomValues(buffer);
  return Array.from(buffer, b => b.toString(16).padStart(2, '0')).join('');
}

declare global {
  interface Document {
    /** Traceparent opcional inyectado por el microfrontend shell contenedor. */
    traceparent?: string;
  }
}
