import { HttpEvent, HttpHandlerFn, HttpRequest } from '@angular/common/http';
import { Observable } from 'rxjs';

export function tracingInterceptor(request: HttpRequest<unknown>, next: HttpHandlerFn): Observable<HttpEvent<unknown>> {
  const traceId = randomHex(16);
  const spanId = randomHex(8);
  const headers = request.headers
    .set('X-Request-Id', crypto.randomUUID())
    .set('traceparent', document.traceparent ?? `00-${traceId}-${spanId}-01`);
  return next(request.clone({headers}));
}

function randomHex(bytes: number): string {
  const buffer = new Uint8Array(bytes);
  crypto.getRandomValues(buffer);
  return Array.from(buffer, value => value.toString(16).padStart(2, '0')).join('');
}

declare global { interface Document { traceparent?: string; } }
