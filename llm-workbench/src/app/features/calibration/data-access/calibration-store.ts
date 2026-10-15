import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import {
  EMPTY,
  Observable,
  catchError,
  exhaustMap,
  finalize,
  map,
  takeWhile,
  tap,
  throwError,
  timer
} from 'rxjs';

import { isTerminalCalibrationRunState } from '../../../shared/models/api.models';
import { aggregateMetrics } from '../models/calibration.models';
import type {
  ActivateCalibrationRequest,
  ActiveCalibration,
  ActivationPreview,
  CalibrationHistoryPage,
  CalibrationMetricsResponse,
  CalibrationProblem,
  CalibrationRun,
  ChallengeAssignment,
  CourseChallenge,
  ChallengeDraftRequest,
  ChallengeOverlay,
  PendingEvaluation,
  RebaseRequest,
  RebaseResult,
  StabilityGroup,
  StartCalibrationRequest
} from '../models/calibration.models';
import { CalibrationApiService } from './calibration-api.service';

/**
 * Estado reactivo del Tab Calibración.
 *
 * Único dueño del estado del flujo: corridas, corrida en seguimiento, métricas
 * PAR-14, calibración activa, asignaciones y diferidos. Los comandos orquestan
 * `CalibrationApiService` y proyectan los errores a `CalibrationProblem`.
 */
@Injectable({ providedIn: 'root' })
export class CalibrationStore {
  private readonly api = inject(CalibrationApiService);
  private inFlightCommands = 0;

  private readonly runsState = signal<readonly CalibrationRun[]>([]);
  private readonly historyState = signal<CalibrationHistoryPage | null>(null);
  private readonly currentRunState = signal<CalibrationRun | null>(null);
  private readonly metricsState = signal<CalibrationMetricsResponse | null>(null);
  private readonly activeCalibrationState = signal<ActiveCalibration | null>(null);
  private readonly assignmentsState = signal<readonly ChallengeAssignment[]>([]);
  private readonly challengesState = signal<readonly CourseChallenge[]>([]);
  private readonly pendingEvaluationsState = signal<readonly PendingEvaluation[]>([]);
  private readonly stabilityGroupsState = signal<readonly StabilityGroup[]>([]);
  private readonly previewState = signal<ActivationPreview | null>(null);
  private readonly overlayState = signal<ChallengeOverlay | null>(null);
  private readonly rebaseResultState = signal<RebaseResult | null>(null);
  private readonly overlayMissingState = signal(false);
  private readonly loadingState = signal(false);
  private readonly errorState = signal<CalibrationProblem | null>(null);

  /** Corridas del curso. */
  readonly runs = this.runsState.asReadonly();
  /** Página actual del historial paginado real (`GET /calibration-history`). */
  readonly history = this.historyState.asReadonly();
  /** Corrida actualmente monitoreada. */
  readonly currentRun = this.currentRunState.asReadonly();
  /** Métricas PAR-14 de la corrida monitoreada. */
  readonly metrics = this.metricsState.asReadonly();
  /** Calibración activa del curso (`null` si no hay ninguna). */
  readonly activeCalibration = this.activeCalibrationState.asReadonly();
  /** Asignaciones de calibración por desafío. */
  readonly assignments = this.assignmentsState.asReadonly();
  /** Desafíos de la cohorte según Desafíos, sin filtrar por estado ni por calibración. */
  readonly challenges = this.challengesState.asReadonly();
  /** Evaluaciones diferidas pendientes. */
  readonly pendingEvaluations = this.pendingEvaluationsState.asReadonly();
  /** Grupos de estabilidad de las corridas del curso. */
  readonly stabilityGroups = this.stabilityGroupsState.asReadonly();
  /** Vista previa de activación vigente. */
  readonly preview = this.previewState.asReadonly();
  /** Overlay de subcalibración cargado. */
  readonly overlay = this.overlayState.asReadonly();
  /** Último resultado de rebase jerárquico. */
  /** El desafío elegido todavía no tiene subcalibración (404 esperado, no un error). */
  readonly overlayMissing = this.overlayMissingState.asReadonly();
  readonly rebaseResult = this.rebaseResultState.asReadonly();
  /** Hay una operación en curso. */
  readonly loading = this.loadingState.asReadonly();
  /** Último error proyectado a RFC 7807. */
  readonly error = this.errorState.asReadonly();

  /** La corrida monitoreada alcanzó un estado terminal. */
  readonly isTerminal = computed(() => {
    const run = this.currentRunState();
    return run !== null && isTerminalCalibrationRunState(run.state);
  });

  /** La corrida monitoreada aprobó y puede activarse. */
  readonly canActivate = computed(() => this.currentRunState()?.state === 'PASSED');

  /** El curso tiene una calibración activa. */
  readonly hasActiveCalibration = computed(() => this.activeCalibrationState() !== null);

  /** El MAE final cumple el umbral PAR-14 (`<= 5`). */
  readonly maePass = computed(() => {
    const metrics = this.metricsState();
    return metrics !== null && metrics.maeFinal <= 5;
  });

  /** El error individual máximo cumple el umbral PAR-14 (`<= 10`). */
  readonly maxErrorPass = computed(() => {
    const metrics = this.metricsState();
    return metrics !== null && metrics.maxIndividualError <= 10;
  });

  /** Las métricas cumplen ambos umbrales PAR-14. */
  readonly passed = computed(() => this.maePass() && this.maxErrorPass());

  loadRuns(courseId: string): Observable<readonly CalibrationRun[]> {
    return this.execute(this.api.listCalibrations(courseId), (runs) => { this.runsState.set(runs); });
  }

  /** Historial paginado real; reemplaza `loadRuns` donde haga falta paginación de verdad. */
  loadHistory(courseId: string, page = 0, size = 20): Observable<CalibrationHistoryPage> {
    return this.execute(this.api.getCalibrationHistory(courseId, page, size), (result) => {
      this.historyState.set(result);
    });
  }

  loadCurrentRun(courseId: string, runId: string): Observable<CalibrationRun> {
    return this.execute(this.api.getCalibrationRun(courseId, runId), (run) => { this.currentRunState.set(run); }
    );
  }

  /**
   * El backend entrega métricas caso-por-caso; se agregan acá a la proyección PAR-14,
   * usando el MAE y el error máximo oficiales de la corrida si ya está cargada.
   */
  loadMetrics(courseId: string, runId: string): Observable<CalibrationMetricsResponse> {
    return this.execute(
      this.api.getCalibrationMetrics(courseId, runId).pipe(
        map((raw) => {
          const run = this.currentRunState();
          return aggregateMetrics(raw, run?.id === runId ? run : undefined);
        })
      ),
      (metrics) => { this.metricsState.set(metrics); }
    );
  }

  loadStabilityGroups(courseId: string): Observable<readonly StabilityGroup[]> {
    return this.execute(this.api.getStabilityGroups(courseId), (groups) => { this.stabilityGroupsState.set(groups); }
    );
  }

  loadActiveCalibration(courseId: string): Observable<ActiveCalibration | null> {
    return this.execute(this.api.getActiveCalibration(courseId), (active) => { this.activeCalibrationState.set(active); }
    );
  }

  loadChallengeAssignments(courseId: string): Observable<readonly ChallengeAssignment[]> {
    return this.execute(this.api.getChallengeAssignments(courseId), (assignments) => { this.assignmentsState.set(assignments); }
    );
  }

  loadCourseChallenges(courseId: string): Observable<readonly CourseChallenge[]> {
    return this.execute(this.api.getCourseChallenges(courseId), (challenges) => { this.challengesState.set(challenges); }
    );
  }

  loadPendingEvaluations(courseId: string): Observable<readonly PendingEvaluation[]> {
    return this.execute(this.api.getPendingEvaluations(courseId), (evaluations) => { this.pendingEvaluationsState.set(evaluations); }
    );
  }

  startCalibration(
    courseId: string,
    body: StartCalibrationRequest,
    idempotencyKey: string
  ): Observable<CalibrationRun> {
    return this.execute(this.api.startCalibration(courseId, body, idempotencyKey), (run) => { this.currentRunState.set(run); }
    );
  }

  previewActivation(courseId: string, runId: string): Observable<ActivationPreview> {
    return this.execute(this.api.getActivationPreview(courseId, runId), (preview) => { this.previewState.set(preview); }
    );
  }

  activateCalibration(
    courseId: string,
    runId: string,
    body: ActivateCalibrationRequest
  ): Observable<ActiveCalibration> {
    return this.execute(this.api.activateCalibration(courseId, runId, body), (active) => {
      this.activeCalibrationState.set(active);
      this.previewState.set(null);
    });
  }

  /**
   * Carga la subcalibración de un desafío. Un 404 no es un error: el desafío todavía no
   * tiene una (`overlayMissing`), y desde la pantalla se puede crear.
   */
  loadChallengeOverlay(courseId: string, challengeId: string): Observable<ChallengeOverlay> {
    this.overlayMissingState.set(false);
    this.overlayState.set(null);
    return this.execute(
      this.api.getChallengeOverlay(courseId, challengeId).pipe(
        catchError((error: unknown) => {
          if (isOverlayMissing(error)) {
            this.overlayMissingState.set(true);
            return EMPTY;
          }
          return throwError(() => error);
        })
      ),
      (overlay) => { this.overlayState.set(overlay); }
    );
  }

  /** Crea la subcalibración del desafío sobre la calibración global activa. */
  createChallengeOverlay(
    courseId: string,
    challengeId: string,
    baselineRunId: string
  ): Observable<ChallengeOverlay> {
    return this.execute(
      this.api.createChallengeOverlay(courseId, challengeId, baselineRunId),
      (overlay) => {
        this.overlayState.set(overlay);
        this.overlayMissingState.set(false);
      }
    );
  }

  saveChallengeDraft(
    courseId: string,
    challengeId: string,
    body: ChallengeDraftRequest
  ): Observable<ChallengeOverlay> {
    return this.execute(this.api.saveChallengeDraft(courseId, challengeId, body), (overlay) => { this.overlayState.set(overlay); }
    );
  }

  rebaseChallenge(
    courseId: string,
    challengeId: string,
    body: RebaseRequest
  ): Observable<RebaseResult> {
    return this.execute(this.api.rebaseChallenge(courseId, challengeId, body), (result) => { this.rebaseResultState.set(result); }
    );
  }

  getReviews(courseId: string, challengeId: string): Observable<ChallengeOverlay> {
    return this.execute(this.api.getReviews(courseId, challengeId), (overlay) => { this.overlayState.set(overlay); }
    );
  }

  /**
   * Sondea una corrida hasta que alcanza un estado terminal.
   *
   * El primer tick es inmediato y luego cada `intervalMs`. Se detiene ante
   * `PASSED`/`FAILED`/`CANCELLED` (estados terminales del contrato). Los ticks
   * que ocurren mientras una petición sigue en vuelo se omiten y un fallo
   * transitorio no detiene el sondeo.
   */
  pollRun(courseId: string, runId: string, intervalMs: number): Observable<CalibrationRun> {
    this.errorState.set(null);
    this.loadingState.set(true);
    return timer(0, intervalMs).pipe(
      exhaustMap(() => this.api.getCalibrationRun(courseId, runId).pipe(
        tap(() => { this.errorState.set(null); }),
        catchError((error: unknown) => {
          this.errorState.set(toCalibrationProblem(error));
          return EMPTY;
        })
      )),
      tap((run) => { this.currentRunState.set(run); }),
      takeWhile((run) => !isTerminalCalibrationRunState(run.state), true),
      finalize(() => { this.loadingState.set(false); })
    );
  }

  /** Limpia todo el estado del tab. */
  reset(): void {
    this.inFlightCommands = 0;
    this.runsState.set([]);
    this.currentRunState.set(null);
    this.metricsState.set(null);
    this.activeCalibrationState.set(null);
    this.assignmentsState.set([]);
    this.challengesState.set([]);
    this.pendingEvaluationsState.set([]);
    this.stabilityGroupsState.set([]);
    this.previewState.set(null);
    this.overlayState.set(null);
    this.rebaseResultState.set(null);
    this.loadingState.set(false);
    this.errorState.set(null);
  }

  private execute<T>(source: Observable<T>, onSuccess: (value: T) => void): Observable<T> {
    if (this.inFlightCommands === 0) {
      this.errorState.set(null);
    }
    this.inFlightCommands += 1;
    this.loadingState.set(true);
    return source.pipe(
      tap((value) => {
        onSuccess(value);
      }),
      catchError((error: unknown) => {
        this.errorState.set(toCalibrationProblem(error));
        return throwError(() => error);
      }),
      finalize(() => {
        this.inFlightCommands = Math.max(0, this.inFlightCommands - 1);
        this.loadingState.set(this.inFlightCommands > 0);
      })
    );
  }
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === 'object' ? (value as Record<string, unknown>) : null;
}

function readString(source: Record<string, unknown> | null, key: string): string | undefined {
  const value = source?.[key];
  return typeof value === 'string' ? value : undefined;
}

/** Código con el que el backend dice que el desafío todavía no tiene subcalibración. */
export const OVERLAY_MISSING_CODE = 'CALIBRATION_CHALLENGE_NOT_ELIGIBLE';

/** El desafío no tiene subcalibración: 409 con el código del backend (o 404, como responden los mocks). */
export function isOverlayMissing(error: unknown): boolean {
  if (!(error instanceof HttpErrorResponse)) {
    return false;
  }
  return (
    error.status === 404 ||
    (error.status === 409 && readString(asRecord(error.error), 'code') === OVERLAY_MISSING_CODE)
  );
}

/** Mensaje en español para un error sin cuerpo `ProblemDetail`: nunca el texto crudo de Angular, que trae la URL interna. */
export function friendlyStatusMessage(status: number): string {
  if (status === 0) {
    return 'No se pudo conectar con el servicio. Revisá la conexión e intentá de nuevo.';
  }
  if (status === 400 || status === 422) {
    return 'La solicitud no es válida. Revisá los datos e intentá de nuevo.';
  }
  if (status === 401 || status === 403) {
    return 'Tu sesión no tiene permiso para hacer esto. Probá con otra sesión desde el selector del encabezado.';
  }
  if (status === 404) {
    return 'No se encontró lo que se pidió.';
  }
  if (status === 409) {
    return 'La operación chocó con otro cambio. Recargá la pantalla y volvé a intentar.';
  }
  if (status >= 500) {
    return 'El servicio tuvo un error temporal. Reintentá en unos instantes.';
  }
  return 'No se pudo completar la operación.';
}

function toCalibrationProblem(error: unknown): CalibrationProblem {
  if (error instanceof HttpErrorResponse) {
    const body = asRecord(error.error);
    const detail = readString(body, 'detail') ?? friendlyStatusMessage(error.status);
    const code = readString(body, 'code');
    const requestId = readString(body, 'requestId') ?? error.headers.get('X-Request-Id') ?? undefined;
    return {
      status: error.status,
      detail,
      ...(code === undefined ? {} : { code }),
      ...(requestId === undefined ? {} : { requestId })
    };
  }
  if (error instanceof Error) {
    return { status: 0, detail: error.message };
  }
  return { status: 0 };
}
