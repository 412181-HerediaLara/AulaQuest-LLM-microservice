import {
  HttpErrorResponse,
  HttpHeaders,
  HttpResponse,
  type HttpEvent,
  type HttpInterceptorFn
} from '@angular/common/http';
import { inject } from '@angular/core';
import { Observable, of, switchMap, throwError, timer } from 'rxjs';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import { matchMockRoute, mockResponseHeaders, type MockRouteMatch } from '../../data/mock/mock-router';

function statusTextFor(status: number): string {
  switch (status) {
    case 200:
      return 'OK';
    case 201:
      return 'Created';
    case 202:
      return 'Accepted';
    case 204:
      return 'No Content';
    case 400:
      return 'Bad Request';
    case 404:
      return 'Not Found';
    case 409:
      return 'Conflict';
    case 422:
      return 'Unprocessable Entity';
    case 500:
      return 'Internal Server Error';
    default:
      return '';
  }
}

function emitMock(match: MockRouteMatch, url: string): Observable<HttpEvent<unknown>> {
  const headers = new HttpHeaders({ ...mockResponseHeaders() });
  if (match.status >= 400) {
    return throwError(
      () =>
        new HttpErrorResponse({
          status: match.status,
          statusText: match.statusText ?? statusTextFor(match.status),
          url,
          error: match.body,
          headers
        })
    );
  }
  return of(
    new HttpResponse({
      status: match.status,
      statusText: match.statusText ?? statusTextFor(match.status),
      url,
      body: match.body,
      headers
    })
  );
}

/**
 * Corta las requests en modo `MOCK` y las resuelve con las fixtures de
 * `mock-router.ts`, sin salir a la red. Simula latencia cuando la ruta la
 * declara y devuelve `HttpErrorResponse` para los `ProblemDetail` configurados.
 *
 * Las rutas desconocidas caen a `next` (no se mockea lo que no se conoce) para
 * no ocultar errores de integración.
 */
export const mockBackendInterceptor: HttpInterceptorFn = (req, next) => {
  const store = inject(WorkbenchContextStore);

  if (store.mode() !== 'MOCK') {
    return next(req);
  }

  const match = matchMockRoute({ method: req.method, url: req.url, body: req.body });
  if (match === null) {
    return next(req);
  }

  const latencyMs = match.latencyMs ?? 0;
  if (latencyMs > 0) {
    return timer(latencyMs).pipe(switchMap(() => emitMock(match, req.url)));
  }
  return emitMock(match, req.url);
};
