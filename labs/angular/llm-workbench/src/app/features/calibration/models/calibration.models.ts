/**
 * Contratos de dominio de la feature Calibración.
 *
 * Espejo TypeScript de los DTOs que emite el backend `llm-service` (Jackson en
 * camelCase). Todos los tipos son inmutables: el Workbench nunca muta una
 * respuesta HTTP, sólo la proyecta a signals y view-models.
 *
 * `CalibrationRunState` se reutiliza desde `shared/models/api.models.ts` para no
 * duplicar la máquina de estados transversal (U01).
 */

import type {
  CalibrationRunState,
  IsoDateTime,
  Uuid
} from '../../../shared/models/api.models';

export type { CalibrationRunState };

/**
 * Cuerpo de `POST /courses/{courseId}/calibrations`.
 *
 * El modelo candidato lo elige el servidor; el caller sólo declara rúbrica y
 * golden set publicados.
 */
export interface StartCalibrationRequest {
  readonly rubricVersionId: Uuid;
  readonly goldenSetVersionId: Uuid;
}

/**
 * Corrida de calibración global de curso.
 *
 * Campos marcados "backend real" son los que efectivamente emite
 * `CalibrationRunResponse.java`; los demás se conservan opcionales por
 * compatibilidad con vistas existentes, pero no deben asumirse presentes.
 */
export interface CalibrationRun {
  readonly id: Uuid;
  readonly courseId: Uuid;
  readonly rubricVersionId: Uuid;
  readonly goldenSetVersionId: Uuid;
  readonly state: CalibrationRunState;
  readonly createdAt: IsoDateTime;
  readonly updatedAt: IsoDateTime;
  readonly failureReason?: string;
  readonly failureDetail?: string;
  // Campos reales de CalibrationRunResponse.java no cubiertos arriba:
  readonly stage?: string;
  readonly progress?: number;
  readonly modelDeploymentId?: Uuid;
  readonly maeFinal?: number;
  readonly maxIndividualError?: number;
  readonly reason?: string;
  readonly finishedAt?: IsoDateTime;
  readonly failureCode?: string;
  readonly expirationReason?: string;
}

/** Error de una evaluación individual contra el puntaje humano. */
export interface CalibrationMetric {
  readonly caseId: Uuid;
  /** Subcriterio de una rúbrica jerárquica; `null` en la rúbrica global. */
  readonly subcriterionId: string | null;
  /** Dimensión de la rúbrica global (por ejemplo `AUTONOMY`); `null` en rúbricas jerárquicas. */
  readonly dimension?: string | null;
  readonly humanScore: number;
  readonly modelScore: number;
  readonly absoluteError: number;
  readonly threshold: number;
}

/**
 * Respuesta agregada de métricas PAR-14, consumida por la UI.
 *
 * Aprueba cuando `maeFinal <= 5` y `maxIndividualError <= 10`.
 *
 * **El backend NO emite esta forma.** `GET .../calibrations/{runId}/metrics`
 * (`CalibrationRunMetricsController`, DTO `CalibrationMetricsResponse.java`)
 * responde solo `{ run_id, metrics: [...] }` sin agregados: ver
 * `RawCalibrationMetrics` abajo. `aggregateMetrics()` convierte uno en el otro;
 * `CalibrationStore.loadMetrics` debe llamarlo, nunca asignar la respuesta cruda
 * directamente a este tipo.
 */
export interface CalibrationMetricsResponse {
  readonly runId: Uuid;
  readonly maeFinal: number;
  readonly maxIndividualError: number;
  readonly dimensionErrors: Readonly<Record<string, number>>;
  readonly caseMetrics: readonly CalibrationMetric[];
  readonly passed: boolean;
}

/** Forma real de `GET .../calibrations/{runId}/metrics`: sin agregados. */
export interface RawCalibrationMetrics {
  readonly runId: Uuid;
  readonly metrics: readonly CalibrationMetric[];
}

/** Cifras PAR-14 oficiales de la corrida, calculadas por el backend (MAE ponderado por caso). */
export interface OfficialRunMetrics {
  readonly maeFinal?: number | null;
  readonly maxIndividualError?: number | null;
}

/** Clave con la que se agrupa una métrica: la dimensión global o, si no, el subcriterio. */
export function metricKey(metric: CalibrationMetric): string {
  return metric.dimension ?? metric.subcriterionId ?? '';
}

/**
 * Agrega las métricas caso-por-caso que entrega el backend en la proyección
 * PAR-14 que consume la UI (`CalibrationMetricsResponse`).
 *
 * `maeFinal` y `maxIndividualError` son las cifras oficiales de la corrida
 * cuando se las pasa (`official`): el backend pondera el error de cada caso, y
 * un promedio simple de las filas daría otro número. Sin ellas se derivan de las
 * filas: promedio y máximo de `absoluteError`. `dimensionErrors` es el error
 * **máximo** por dimensión, porque PAR-14 exige que ningún error individual
 * supere el umbral y un promedio lo ocultaría. `passed` aplica los umbrales
 * (`maeFinal <= 5` y `maxIndividualError <= 10`). Con 0 filas y sin cifras
 * oficiales, se considera aprobado trivialmente (nada que reprobar).
 */
export function aggregateMetrics(
  raw: RawCalibrationMetrics,
  official?: OfficialRunMetrics
): CalibrationMetricsResponse {
  const items = raw.metrics;
  const officialMae = official?.maeFinal ?? null;
  const officialMax = official?.maxIndividualError ?? null;

  let totalAbsError = 0;
  let maxError = 0;
  const dimensionErrors: Record<string, number> = {};
  for (const item of items) {
    totalAbsError += item.absoluteError;
    maxError = Math.max(maxError, item.absoluteError);
    const key = metricKey(item);
    dimensionErrors[key] = Math.max(dimensionErrors[key] ?? 0, item.absoluteError);
  }

  const maeFinal = officialMae ?? (items.length === 0 ? 0 : totalAbsError / items.length);
  const maxIndividualError = officialMax ?? maxError;
  return {
    runId: raw.runId,
    maeFinal,
    maxIndividualError,
    dimensionErrors,
    caseMetrics: items,
    passed: maeFinal <= 5 && maxIndividualError <= 10
  };
}

/** Página de `GET /courses/{courseId}/calibration-history` (historial real paginado). */
export interface CalibrationHistoryPage {
  readonly items: readonly CalibrationRun[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
}

/** Grupo de estabilidad: corridas equivalentes con distinta semilla. */
export interface StabilityGroup {
  readonly groupKey: string;
  readonly maeSpread: number;
  readonly runs: readonly CalibrationRun[];
}

/** Vista previa de activación con token de un solo uso. */
export interface ActivationPreview {
  readonly previewToken: string;
  readonly migrableChallengeIds: readonly Uuid[];
  readonly lockedChallengeIds: readonly Uuid[];
}

/** Cuerpo de `POST /courses/{courseId}/calibrations/{runId}/activate`. */
export interface ActivateCalibrationRequest {
  readonly previewToken: string;
  readonly challengeIds: readonly Uuid[];
}

/**
 * Calibración activa del curso.
 *
 * Backend real (`ActiveCalibrationResponse.java`, `CourseEvaluationStatusController`):
 * solo `courseId`, `calibrationRunId`, `activatedAt`. Los demás campos quedan
 * opcionales por compatibilidad con vistas existentes, pero el backend no los
 * envía hoy.
 */
export interface ActiveCalibration {
  readonly courseId: Uuid;
  readonly calibrationRunId: Uuid;
  readonly activatedAt: IsoDateTime;
  readonly runId?: Uuid;
  readonly rubricVersionId?: Uuid;
  readonly goldenSetVersionId?: Uuid;
  readonly activatedBy?: Uuid;
}

/**
 * Asignación de una calibración a un desafío del curso.
 *
 * Backend real (`ChallengeAssignmentResponse.java`): `challengeId`,
 * `calibrationRunId`, `lockedAt`. `challengeName`/`isOverlay`/`active` NO
 * vienen del backend; `AssignmentsPanelComponent` los deriva (ver ese archivo).
 */
export interface ChallengeAssignment {
  readonly challengeId: Uuid;
  readonly calibrationRunId: Uuid;
  readonly lockedAt?: IsoDateTime;
  readonly challengeName?: string;
  readonly isOverlay?: boolean;
  readonly active?: boolean;
}

/**
 * Evaluación diferida pendiente de resolver.
 *
 * Backend real (`PendingEvaluationResponse.java`, `CourseEvaluationStatusController`):
 * `id`, `attemptId`, `assignmentId`, `calibrationRunId`, `state`, `reason`, `queuedAt`.
 * `evaluationId`/`challengeId`/`createdAt` se conservan opcionales por
 * compatibilidad; `PendingEvaluationsComponent` ya no depende de ellos.
 */
export interface PendingEvaluation {
  readonly id: Uuid;
  readonly attemptId: Uuid;
  readonly assignmentId: Uuid;
  readonly calibrationRunId: Uuid;
  readonly state: string;
  readonly reason: string;
  readonly queuedAt: IsoDateTime;
  readonly evaluationId?: Uuid;
  readonly challengeId?: Uuid;
  readonly createdAt?: IsoDateTime;
}

/**
 * Proyección local de un error RFC 7807 para el estado del store.
 *
 * El modelo canónico de `ProblemDetail` pertenece a `core/http` (A03); esta
 * proyección mínima permite operar la feature sin acoplarla a esa capa.
 */
export interface CalibrationProblem {
  readonly status: number;
  readonly detail?: string;
  readonly code?: string;
  readonly requestId?: string;
}
