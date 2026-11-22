import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of, throwError } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { DATA_SOURCE_MODE, type DataSourceMode } from '../../../core/config/data-source.token';
import type {
  ActivateCalibrationRequest,
  ActiveCalibration,
  ActivationPreview,
  CalibrationHistoryPage,
  CalibrationRun,
  RawCalibrationMetrics,
  ChallengeAssignment,
  PendingEvaluation,
  StabilityGroup,
  StartCalibrationRequest
} from '../models/calibration.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

/**
 * Cliente HTTP tipado de la feature Calibración.
 *
 * No mantiene estado: cada método devuelve un `Observable<T>` y delega la
 * correlación (`X-Request-Id`, `traceparent`) e idempotencia a los interceptores
 * de `core/http` (A03). `startCalibration` recibe la `Idempotency-Key` explícita
 * para poder reutilizarla en reintentos desde el store.
 */
@Injectable({ providedIn: 'root' })
export class CalibrationApiService {
  private readonly http = inject(HttpClient);

  /** Modo de fuente de datos resuelto en runtime (`LIVE` por defecto). */
  readonly mode: DataSourceMode = inject(DATA_SOURCE_MODE, { optional: true }) ?? 'LIVE';

  private readonly base = environment.baseUrl;

  private coursePath(courseId: string): string {
    return `${this.base}/courses/${courseId}`;
  }

  startCalibration(
    courseId: string,
    body: StartCalibrationRequest,
    idempotencyKey: string
  ): Observable<CalibrationRun> {
    return this.http.post<CalibrationRun>(`${this.coursePath(courseId)}/calibrations`, body, {
      headers: { 'Idempotency-Key': idempotencyKey }
    });
  }

  listCalibrations(courseId: string): Observable<readonly CalibrationRun[]> {
    return this.http
      .get<ItemsPage<CalibrationRun>>(`${this.coursePath(courseId)}/calibrations`)
      .pipe(map((page) => page.items));
  }

  /** `GET /calibration-history`, paginado real (`CalibrationHistoryController`). */
  getCalibrationHistory(
    courseId: string,
    page: number,
    size: number
  ): Observable<CalibrationHistoryPage> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<CalibrationHistoryPage>(
      `${this.coursePath(courseId)}/calibration-history`,
      { params }
    );
  }

  getCalibrationRun(courseId: string, runId: string): Observable<CalibrationRun> {
    return this.http.get<CalibrationRun>(
      `${this.coursePath(courseId)}/calibrations/${runId}`
    );
  }

  /** El backend responde sin agregados; ver `aggregateMetrics` en `calibration.models.ts`. */
  getCalibrationMetrics(courseId: string, runId: string): Observable<RawCalibrationMetrics> {
    return this.http.get<RawCalibrationMetrics>(
      `${this.coursePath(courseId)}/calibrations/${runId}/metrics`
    );
  }

  getStabilityGroups(courseId: string): Observable<readonly StabilityGroup[]> {
    return this.http
      .get<ItemsPage<StabilityGroup>>(`${this.coursePath(courseId)}/calibrations/stability-groups`)
      .pipe(map((page) => page.items));
  }

  getActivationPreview(courseId: string, runId: string): Observable<ActivationPreview> {
    return this.http.post<ActivationPreview>(
      `${this.coursePath(courseId)}/calibrations/${runId}/activate-preview`,
      {}
    );
  }

  activateCalibration(
    courseId: string,
    runId: string,
    body: ActivateCalibrationRequest
  ): Observable<ActiveCalibration> {
    return this.http.post<ActiveCalibration>(
      `${this.coursePath(courseId)}/calibrations/${runId}/activate`,
      body
    );
  }

  /**
   * Devuelve `null` cuando el curso no tiene calibración activa (HTTP 404);
   * cualquier otro error se propaga intacto para que lo normalice el store.
   */
  getActiveCalibration(courseId: string): Observable<ActiveCalibration | null> {
    return this.http
      .get<ActiveCalibration>(`${this.coursePath(courseId)}/active-calibration`)
      .pipe(
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 404) {
            return of(null);
          }
          return throwError(() => error);
        })
      );
  }

  getChallengeAssignments(courseId: string): Observable<readonly ChallengeAssignment[]> {
    return this.http
      .get<ItemsPage<ChallengeAssignment>>(
        `${this.coursePath(courseId)}/challenge-calibration-assignments`
      )
      .pipe(map((page) => page.items));
  }

  getPendingEvaluations(courseId: string): Observable<readonly PendingEvaluation[]> {
    return this.http
      .get<ItemsPage<PendingEvaluation>>(`${this.coursePath(courseId)}/pending-evaluations`)
      .pipe(map((page) => page.items));
  }
}
