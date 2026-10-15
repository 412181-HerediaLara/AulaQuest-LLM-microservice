/**
 * Fixtures offline de la feature Calibración (modo Seed/Mock).
 *
 * Reflejan la semilla `WorkbenchCalibrationSeed` del backend: curso `2222…`,
 * actor `1111…`, rúbrica `1000…0002` y golden set `3333…3331`. El
 * `mockBackendInterceptor` (A03) los consume para responder sin salir a la red.
 */

import {
  DEFAULT_CHALLENGE_ID,
  DEFAULT_COURSE_COHORTE_ID,
  DEFAULT_GOLDEN_SET_ID,
  DEFAULT_RUBRIC_ID,
  DEFAULT_TEACHER_ACTOR_ID
} from '../../core/config/workbench-config';
import type {
  ActiveCalibration,
  ActivationPreview,
  CalibrationMetric,
  CalibrationMetricsResponse,
  CalibrationProblem,
  CalibrationRun,
  ChallengeAssignment,
  CourseChallenge,
  ChallengeOverlay,
  PendingEvaluation,
  RebaseResult,
  StabilityGroup
} from '../../features/calibration/models/calibration.models';

export const FIXTURE_COURSE_ID = DEFAULT_COURSE_COHORTE_ID;
export const FIXTURE_ACTOR_ID = DEFAULT_TEACHER_ACTOR_ID;
export const FIXTURE_RUBRIC_VERSION_ID = DEFAULT_RUBRIC_ID;
export const FIXTURE_GOLDEN_SET_VERSION_ID = DEFAULT_GOLDEN_SET_ID;
export const FIXTURE_CHALLENGE_ID = DEFAULT_CHALLENGE_ID;

/** Corrida principal de la semilla (la que `activate` puede activar). */
export const FIXTURE_RUN_ID = '55555555-5555-5555-5555-555555555555';
export const FIXTURE_RUN_QUEUED_ID = '55555555-5555-5555-5555-555555555501';
export const FIXTURE_RUN_RUNNING_ID = '55555555-5555-5555-5555-555555555502';
export const FIXTURE_RUN_FAILED_ID = '55555555-5555-5555-5555-555555555504';
export const FIXTURE_RUN_PASSED_B_ID = '55555555-5555-5555-5555-555555555505';
export const FIXTURE_RUN_PASSED_C_ID = '55555555-5555-5555-5555-555555555506';

export const FIXTURE_PREVIEW_TOKEN = 'mock-preview-3f2a';
export const FIXTURE_STALE_PREVIEW_TOKEN = 'mock-stale';

export const FIXTURE_CREATED_AT = '2026-10-04T10:00:00Z';
export const FIXTURE_UPDATED_AT = '2026-10-04T10:05:00Z';

const SUBSCORE_DIMENSIONS = [
  'AUTONOMY',
  'CLARITY',
  'PROGRESSION',
  'COMPLIANCE',
  'EFFICIENCY'
] as const;

const CASE_IDS = ['case-01', 'case-02', 'case-03', 'case-04', 'case-05'] as const;

function metric(
  caseId: string,
  subcriterionId: string,
  humanScore: number,
  modelScore: number,
  threshold: number
): CalibrationMetric {
  return {
    caseId,
    subcriterionId,
    humanScore,
    modelScore,
    absoluteError: Math.abs(humanScore - modelScore),
    threshold
  };
}

function caseMetrics(
  modelScores: readonly (readonly number[])[],
  threshold: number
): readonly CalibrationMetric[] {
  return modelScores.flatMap((scores, caseIndex) =>
    SUBSCORE_DIMENSIONS.map((dimension, dimensionIndex) =>
      metric(
        CASE_IDS[caseIndex] ?? `case-0${String(caseIndex + 1)}`,
        dimension,
        90,
        scores[dimensionIndex] ?? 90,
        threshold
      )
    )
  );
}

function run(
  id: string,
  state: CalibrationRun['state'],
  failure?: { readonly reason: string; readonly detail: string }
): CalibrationRun {
  return {
    id,
    courseId: FIXTURE_COURSE_ID,
    rubricVersionId: FIXTURE_RUBRIC_VERSION_ID,
    goldenSetVersionId: FIXTURE_GOLDEN_SET_VERSION_ID,
    state,
    createdAt: FIXTURE_CREATED_AT,
    updatedAt: FIXTURE_UPDATED_AT,
    ...(failure === undefined ? {} : { failureReason: failure.reason, failureDetail: failure.detail })
  };
}

/** Una corrida por cada estado relevante del monitor. */
export const FIXTURE_RUN_QUEUED = run(FIXTURE_RUN_QUEUED_ID, 'QUEUED');
export const FIXTURE_RUN_RUNNING = run(FIXTURE_RUN_RUNNING_ID, 'RUNNING');
export const FIXTURE_RUN_PASSED = run(FIXTURE_RUN_ID, 'PASSED');
export const FIXTURE_RUN_FAILED = run(FIXTURE_RUN_FAILED_ID, 'FAILED', {
  reason: 'MALFORMED_MODEL_RESPONSE',
  detail: 'El modelo respondió, pero no devolvió los cinco puntajes enteros requeridos.'
});

export const FIXTURE_RUNS: readonly CalibrationRun[] = [
  FIXTURE_RUN_QUEUED,
  FIXTURE_RUN_RUNNING,
  FIXTURE_RUN_PASSED,
  FIXTURE_RUN_FAILED
];

/** Métricas PAR-14 que aprueban (MAE 2.6, máximo individual 10). */
export const FIXTURE_METRICS_PASSED: CalibrationMetricsResponse = {
  runId: FIXTURE_RUN_ID,
  maeFinal: 2.6,
  maxIndividualError: 10,
  dimensionErrors: {
    AUTONOMY: 3.2,
    CLARITY: 1.8,
    PROGRESSION: 0.8,
    COMPLIANCE: 2.6,
    EFFICIENCY: 4.6
  },
  caseMetrics: caseMetrics(
    [
      [88, 90, 92, 90, 86],
      [82, 88, 90, 84, 80],
      [91, 89, 90, 93, 88],
      [85, 84, 88, 86, 83],
      [90, 90, 90, 90, 90]
    ],
    10
  ),
  passed: true
};

/** Métricas PAR-14 que reprueban (MAE 6.2, máximo individual 12). */
export const FIXTURE_METRICS_FAILED: CalibrationMetricsResponse = {
  runId: FIXTURE_RUN_FAILED_ID,
  maeFinal: 6.2,
  maxIndividualError: 12,
  dimensionErrors: {
    AUTONOMY: 8,
    CLARITY: 7,
    PROGRESSION: 3,
    COMPLIANCE: 5,
    EFFICIENCY: 10
  },
  caseMetrics: caseMetrics(
    [
      [84, 88, 92, 80, 78],
      [80, 78, 86, 84, 82]
    ],
    10
  ),
  passed: false
};

/** Grupo de estabilidad con tres corridas aprobadas y `maeSpread` acotado. */
export const FIXTURE_STABILITY_GROUPS: readonly StabilityGroup[] = [
  {
    groupKey: 'group-55555555',
    maeSpread: 0.42,
    runs: [
      FIXTURE_RUN_PASSED,
      run(FIXTURE_RUN_PASSED_B_ID, 'PASSED'),
      run(FIXTURE_RUN_PASSED_C_ID, 'PASSED')
    ]
  }
];

/** Preview con dos desafíos migrables y uno bloqueado. */
export const FIXTURE_ACTIVATION_PREVIEW: ActivationPreview = {
  previewToken: FIXTURE_PREVIEW_TOKEN,
  migrableChallengeIds: ['ch-pila-01', 'ch-tree-02'],
  lockedChallengeIds: ['ch-rec-01']
};

/** Calibración activa resultante de activar la corrida principal. */
export const FIXTURE_ACTIVE_CALIBRATION: ActiveCalibration = {
  courseId: FIXTURE_COURSE_ID,
  calibrationRunId: FIXTURE_RUN_ID,
  runId: FIXTURE_RUN_ID,
  rubricVersionId: FIXTURE_RUBRIC_VERSION_ID,
  goldenSetVersionId: FIXTURE_GOLDEN_SET_VERSION_ID,
  activatedAt: FIXTURE_UPDATED_AT,
  activatedBy: FIXTURE_ACTOR_ID
};

/** Desafíos de la cohorte que LLM pide a Desafíos: todos los estados, sin filtrar. */
export const FIXTURE_COURSE_CHALLENGES: readonly CourseChallenge[] = [
  { id: 'ch-pila-01', title: 'Pilas con arreglos', status: 'PUBLISHED' },
  { id: 'ch-tree-02', title: 'Árboles binarios de búsqueda', status: 'PUBLISHED' },
  { id: 'ch-rec-01', title: 'Recursión', status: 'DRAFT' },
  { id: 'ch-old-09', title: 'Listas enlazadas (versión anterior)', status: 'ARCHIVED' }
];

export const FIXTURE_CHALLENGE_ASSIGNMENTS: readonly ChallengeAssignment[] = [
  {
    challengeId: 'ch-pila-01',
    challengeName: 'Pilas con arreglos',
    calibrationRunId: FIXTURE_RUN_ID,
    isOverlay: false,
    active: true
  },
  {
    challengeId: 'ch-tree-02',
    challengeName: 'Árboles binarios de búsqueda',
    calibrationRunId: FIXTURE_RUN_ID,
    isOverlay: true,
    active: true
  },
  {
    challengeId: 'ch-rec-01',
    challengeName: 'Recursión',
    calibrationRunId: FIXTURE_RUN_FAILED_ID,
    isOverlay: false,
    active: false
  }
];

export const FIXTURE_PENDING_EVALUATIONS: readonly PendingEvaluation[] = [
  {
    id: '66666666-6666-6666-6666-666666666601',
    assignmentId: 'ch-pila-01',
    calibrationRunId: FIXTURE_RUN_ID,
    state: 'QUEUED',
    attemptId: '77777777-7777-7777-7777-777777777701',
    reason: 'Calibración recién activada; el intento espera re-evaluación.',
    queuedAt: FIXTURE_CREATED_AT
  },
  {
    id: '66666666-6666-6666-6666-666666666602',
    assignmentId: 'ch-tree-02',
    calibrationRunId: FIXTURE_RUN_ID,
    state: 'QUEUED',
    attemptId: '77777777-7777-7777-7777-777777777702',
    reason: 'Asignación bloqueada en el preview de activación.',
    queuedAt: FIXTURE_UPDATED_AT
  }
];

export const FIXTURE_CHALLENGE_OVERLAY: ChallengeOverlay = {
  challengeId: FIXTURE_CHALLENGE_ID,
  courseId: FIXTURE_COURSE_ID,
  baselineRunId: FIXTURE_RUN_ID,
  revision: 3,
  state: 'READY',
  goldenSetMode: 'INHERITED',
  skillActions: []
};

/** Resultado de rebase con conflictos que bloquean la corrida (D-74). */
export const FIXTURE_REBASE_RESULT: RebaseResult = {
  status: 'CONFLICTED',
  conflicts: ['AUTONOMY', 'EFFICIENCY']
};

/** RFC 7807 para el 409 de preview de activación obsoleto. */
export const FIXTURE_PROBLEM_409: CalibrationProblem = {
  status: 409,
  code: 'GENERIC_ERROR',
  detail: 'Confirmación de migración inválida',
  requestId: 'req-fixture-409'
};

/** RFC 7807 para el 422 de validación de precondiciones. */
export const FIXTURE_PROBLEM_422: CalibrationProblem = {
  status: 422,
  code: 'VALIDATION_ERROR',
  detail: 'No se puede activar una corrida que no está en estado PASSED.',
  requestId: 'req-fixture-422'
};
