import type { Uuid } from '../../../shared/models/api.models';

export type GoldenSetScope = 'COURSE' | 'PLATFORM';
export type GoldenSetVersionState = 'DRAFT' | 'PUBLISHED' | 'SUPERSEDED';
export type CaseReviewState = 'DRAFT' | 'ACCEPTED' | 'REJECTED';

/** Tamaño máximo aceptado por la operación batch del backend. */
export const GOLDEN_SET_DETAILS_BATCH_LIMIT = 100;

export interface ChatMessage {
  /** Backend acepta exactamente `STUDENT`/`TUTOR` en mayúsculas (ver `GoldenSetImportService`). */
  readonly role: 'STUDENT' | 'TUTOR';
  readonly content: string;
}

export interface GoldenSetCaseSummary {
  readonly id: Uuid;
  readonly order: number;
  readonly author: Uuid;
  readonly reviewState: CaseReviewState;
}

export interface GoldenSetCaseDetail extends GoldenSetCaseSummary {
  readonly transcript: readonly ChatMessage[];
  readonly challengeContext?: Record<string, unknown>;
  readonly metadata?: Record<string, unknown>;
  readonly source: string;
  readonly referenceScores: Record<string, number>;
  readonly referenceFeedback?: Record<string, unknown>;
  /** Motivo escrito por el docente para cada puntaje de referencia, por dimensión. */
  readonly scoreJustifications?: Record<string, string>;
}

/** Corrección de un puntaje de referencia que el docente decide tras ver una calibración. */
export interface ScoreCorrection {
  readonly caseId: Uuid;
  /** Clave de la dimensión de la rúbrica global, por ejemplo `COMPLIANCE`. */
  readonly dimension: string;
  readonly from: number;
  readonly to: number;
  /** Por qué cambia el puntaje: queda guardado como justificación del caso. */
  readonly reason: string;
}

/** Versión del Golden Set publicada con las correcciones aplicadas. */
export interface PublishedCorrection {
  readonly versionId: Uuid;
  readonly version: number;
}

export interface CourseGoldenSetView {
  readonly id: Uuid;
  readonly familyId: Uuid;
  readonly name: string;
  readonly version: number;
  readonly state: GoldenSetVersionState;
  readonly cases: readonly GoldenSetCaseSummary[];
  /** Versión de pack de rúbrica que motivó esta derivación, si corresponde. */
  readonly preparedForRubricVersionId?: Uuid;
  /** Foto congelada de las claves del pack al momento de derivar. */
  readonly preparedDimensionKeys?: readonly string[];
  /** Fecha de creación de la versión (ISO 8601). Cada versión es inmutable,
   * por lo que esta fecha es también su última modificación. */
  readonly createdAt?: string;
  /** Usuario que creó esta versión. */
  readonly createdByUserId?: Uuid;
}

export interface GoldenSetDetail {
  readonly id: Uuid;
  readonly familyId: Uuid;
  readonly name: string;
  readonly version: number;
  readonly state: GoldenSetVersionState;
  readonly cases: readonly GoldenSetCaseDetail[];
  /** Versión de pack de rúbrica que motivó esta derivación, si corresponde. */
  readonly preparedForRubricVersionId?: Uuid;
  /** Foto congelada de las claves del pack al momento de derivar. */
  readonly preparedDimensionKeys?: readonly string[];
}

export interface CreateGoldenSetDraftRequest {
  readonly name: string;
}

export interface GoldenSetCaseInput {
  readonly transcript: readonly ChatMessage[];
  readonly challengeContext?: Record<string, unknown>;
  readonly metadata?: Record<string, unknown>;
  readonly author: string;
  readonly referenceScores: Record<string, number>;
  readonly referenceFeedback?: Record<string, unknown>;
}

export interface EligibleInteraction {
  readonly interactionId: Uuid;
  readonly interactionSummary: string;
  readonly challengeId: string;
  readonly challengeName: string;
}

/** `SyntheticGoldenSetController` solo acepta `count`; no hay perfil de dificultad en el contrato real. */
export interface SyntheticCaseRequest {
  readonly count: number;
}

/** Respuesta 202 Accepted de `POST /synthetic-golden-set-cases`: una propuesta, no un caso inmediato. */
export interface SyntheticProposalResponse {
  readonly id: Uuid;
  readonly state: string;
  readonly items: readonly SyntheticCaseProposal[] | null;
}

export interface SyntheticCaseProposal {
  readonly id: Uuid;
  readonly transcript: unknown;
  readonly challengeContext: unknown;
  readonly author: string;
  readonly reviewState: string;
}

export type ImportBatchState = 'DRAFT' | 'VALIDATING' | 'READY' | 'COMMITTED' | 'FAILED';

export interface ImportBatch {
  readonly id: Uuid;
  readonly goldenSetVersionId: Uuid;
  readonly format: 'JSON' | 'CSV';
  readonly state: ImportBatchState;
  readonly rows: number;
}

export interface CreateImportBatchRequest {
  readonly goldenSetVersionId: Uuid;
  readonly format: 'JSON' | 'CSV';
  readonly rows: readonly Record<string, unknown>[];
}
