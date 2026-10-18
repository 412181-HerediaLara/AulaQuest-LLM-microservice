import {
  HttpContextToken,
  HttpErrorResponse,
  type HttpInterceptorFn
} from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import { idempotencyInterceptor } from './idempotency.interceptor';
import { mockBackendInterceptor } from './mock-backend.interceptor';
import { buildProblemDetail } from './problem-detail.model';
import { requestContextInterceptor, REQUEST_ID_HEADER } from './request-context.interceptor';
import { sessionCookieInterceptor } from './session-cookie.interceptor';
import { wireCaseInterceptor } from './wire-case.interceptor';

/**
 * Suprime el banner para requests cuyo 4xx es parte esperada del flujo (p.ej.
 * `GET /active-calibration` sin calibración activa, que el servicio traduce a
 * `null`, o la lectura de la subcalibración de un desafío que todavía no tiene una).
 */
export const SUPPRESS_PROBLEM_BANNER = new HttpContextToken<boolean>(() => false);

const ACTIVE_CALIBRATION_PATH = /\/active-calibration$/;
/** `GET /challenge-calibrations/{id}/reviews`: así se lee la subcalibración de un desafío. */
const CHALLENGE_OVERLAY_PATH = /\/challenge-calibrations\/[^/]+\/reviews$/;
/** Código con el que el backend dice que el desafío todavía no tiene subcalibración. */
const OVERLAY_MISSING_CODE = 'CALIBRATION_CHALLENGE_NOT_ELIGIBLE';

function suppressesBanner(url: string, status: number, suppressed: boolean, body: unknown): boolean {
  if (suppressed) {
    return true;
  }
  const path = url.split('?')[0]?.split('#')[0] ?? url;
  if (status === 404 && ACTIVE_CALIBRATION_PATH.test(path)) {
    return true;
  }
  const missingOverlay =
    status === 404 ||
    (status === 409 && (body as { code?: string } | null)?.code === OVERLAY_MISSING_CODE);
  return missingOverlay && CHALLENGE_OVERLAY_PATH.test(path);
}

/**
 * Normaliza cualquier `HttpErrorResponse` (status >= 400) a `ProblemDetail`,
 * ecoa el `requestId` de correlación y publica el problema en el store para que
 * lo muestre `ProblemBannerComponent`.
 *
 * Re-lanza el error original (sin stacktraces) para no romper el contrato de
 * `Observable<T>` de los servicios.
 */
export const problemDetailInterceptor: HttpInterceptorFn = (req, next) => {
  const store = inject(WorkbenchContextStore);

  return next(req).pipe(
    catchError((error: unknown) => {
      if (error instanceof HttpErrorResponse && error.status >= 400) {
        const requestId = req.headers.get(REQUEST_ID_HEADER) ?? undefined;
        const problem = buildProblemDetail({
          status: error.status,
          body: error.error,
          requestId,
          instance: error.url ?? req.url
        });
        if (!suppressesBanner(req.url, error.status, req.context.get(SUPPRESS_PROBLEM_BANNER), error.error)) {
          store.setActiveProblem(problem);
        }
      }
      return throwError(() => error);
    })
  );
};

/**
 * Orden recomendado de los interceptores del Workbench para
 * `provideHttpClient(withInterceptors(WORKBENCH_HTTP_INTERCEPTORS))`.
 *
 * `problemDetailInterceptor` va primero (más externo) para observar también los
 * errores que corta `mockBackendInterceptor` sin llegar a la red. Los tres
 * siguientes enriquecen la request (correlación, cookie de sesión, idempotencia) y
 * `mockBackendInterceptor` decide si sale a la red o resuelve con fixtures.
 * `wireCaseInterceptor` va último (más interno): solo debe tocar el tráfico
 * que `mockBackendInterceptor` deja pasar hacia la red real, nunca las
 * respuestas mockeadas (que ya están en camelCase).
 */
export const WORKBENCH_HTTP_INTERCEPTORS = [
  problemDetailInterceptor,
  requestContextInterceptor,
  sessionCookieInterceptor,
  idempotencyInterceptor,
  mockBackendInterceptor,
  wireCaseInterceptor
] as const;
