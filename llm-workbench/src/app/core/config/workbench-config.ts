/**
 * Constantes oficiales de semilla del Workbench.
 *
 * Estos valores reflejan exactamente lo que siembra el backend en modo `workbench`
 * (`WorkbenchCalibrationSeed`) y son los defaults que usan los agentes A02..A10
 * mientras no exista un contexto de curso/actor explícito.
 */

export interface WorkbenchSeedDefaults {
  readonly courseCohorteId: string;
  readonly teacherActorId: string;
  readonly rubricId: string;
  readonly goldenSetId: string;
  readonly challengeId: string;
}

export const DEFAULT_COURSE_COHORTE_ID = '00000000-0000-4000-8000-000000000201';
export const DEFAULT_TEACHER_ACTOR_ID = '00000000-0000-4000-8000-000000000002';
export const DEFAULT_RUBRIC_ID = '10000000-0000-0000-0000-000000000002';
export const DEFAULT_GOLDEN_SET_ID = '33333333-3333-3333-3333-333333333331';
export const DEFAULT_CHALLENGE_ID = '44444444-4444-4444-4444-444444444441';

export const WORKBENCH_DEFAULTS: WorkbenchSeedDefaults = Object.freeze({
  courseCohorteId: DEFAULT_COURSE_COHORTE_ID,
  teacherActorId: DEFAULT_TEACHER_ACTOR_ID,
  rubricId: DEFAULT_RUBRIC_ID,
  goldenSetId: DEFAULT_GOLDEN_SET_ID,
  challengeId: DEFAULT_CHALLENGE_ID
});
