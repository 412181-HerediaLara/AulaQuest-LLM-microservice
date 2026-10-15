import type { Uuid } from '../../../shared/models/api.models';

/**
 * Ciclo de vida de una versión inmutable de skill, alineado con
 * `domain/skill/SkillState.java` y `SkillTransitionRequest.target`.
 */
export type SkillState =
  | 'AVAILABLE'
  | 'UNDER_REVIEW'
  | 'ARCHIVED'
  | 'SUSPENDED'
  | 'DISABLED'
  | 'SECURITY_FAILED';

/**
 * Proyección de `EvaluatorSkillResponse` (catálogo / skills del curso).
 * El identificador canónico es `skillKey`; no existe `id` en el contrato.
 */
export interface EvaluatorSkillSummary {
  readonly skillKey: string;
  readonly name: string;
  readonly description: string;
  readonly toolType?: string;
  readonly isActive?: boolean;
  readonly tags: readonly string[];
  readonly isFavorite: boolean;
  readonly visibility?: 'PUBLIC' | 'PRIVATE';
}

/** Proyección de `SkillVersionResponse`. */
export interface EvaluatorSkillVersion {
  readonly skillVersionId: Uuid;
  readonly artifactId: Uuid;
  readonly skillKey: string;
  readonly name: string;
  readonly description: string;
  readonly version: number;
  readonly state: SkillState;
  readonly contentHash: string;
  readonly contentMarkdown?: string | null;
}

/** Skill del evaluador con su estado de activación en el curso. */
export interface CourseSkillAttachment {
  readonly skillKey: string;
  readonly name: string;
  readonly description: string;
  readonly version: number;
  readonly isActive: boolean;
  readonly tags: readonly string[];
  readonly isFavorite: boolean;
}

/** Cuerpo de `CreateSkillRequest`; `contentMarkdown` es obligatorio. */
export interface CreateSkillRequest {
  readonly skillKey?: string;
  readonly name: string;
  readonly description?: string;
  readonly visibility?: 'PUBLIC' | 'PRIVATE';
  readonly contentMarkdown: string;
  readonly courseCohortId?: Uuid;
}

/** Cuerpo de `PATCH /evaluator-skills/{skillKey}`; todos los campos opcionales. */
export interface UpdateSkillMetadataRequest {
  readonly name?: string;
  readonly description?: string;
  readonly visibility?: 'PUBLIC' | 'PRIVATE';
}

/** Cuerpo del clonado versionado (`POST /evaluator-skill-versions/{id}/clones`). */
export interface CloneSkillVersionRequest {
  readonly targetSkillKey: string;
}

/** Cuerpo del clonado legacy por clave (`POST /evaluator-skills/{skillKey}/clones`). */
export interface CloneSkillLegacyRequest {
  readonly newSkillKey: string;
  readonly newName: string;
}

/** Cuerpo de `POST /courses/{courseId}/evaluator-skill-attachments`. */
export interface AttachSkillVersionsRequest {
  readonly challengeId?: Uuid;
  readonly skillVersionIds: readonly Uuid[];
}

/** Cuerpo de `CreateSkillVersionRequest`; `contentMarkdown` es obligatorio. */
export interface CreateSkillVersionRequest {
  readonly contentMarkdown: string;
  readonly versionNumber?: number;
  readonly courseCohortId?: Uuid;
}

/** Cuerpo de `SkillTransitionRequest`. */
export interface SkillTransitionRequest {
  readonly target: SkillState;
  readonly reason: string;
}

/** Proyección de `ContextBudgetEstimate` (`/evaluator-skill-context/estimate`). */
export interface ContextBudgetEstimate {
  readonly model: string;
  readonly estimatedTokens: number;
  readonly limitTokens: number;
  readonly components: Readonly<Record<string, number>>;
  readonly exactTokenizer: boolean;
  readonly withinLimit: boolean;
}
