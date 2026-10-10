/**
 * Modelos de datos del generador de evaluaciones (HU #7085, EP-11).
 * Reflejan los contratos de OpenAPI de llm-service (docs/contracts/llm-service.openapi.yaml).
 */

export type QuestionType = 'MULTIPLE_CHOICE' | 'TRUE_FALSE' | 'SINGLE_WORD' | 'ESSAY';

export type QuestionDifficulty = 'EASY' | 'MEDIUM' | 'HARD';

export type QuestionReviewStatus = 'PENDING' | 'APPROVED' | 'DISCARDED';

export type GenerationJobState = 'PENDING' | 'GENERATING' | 'READY' | 'FAILED';

export type DraftStatus = 'IN_REVIEW' | 'APPROVED';

export interface DocumentReference {
  document_id: string;
  page_from?: number;
  page_to?: number;
}

export interface GenerationRequestPayload {
  kind: 'THEORY';
  total_questions: number;
  type_percent: Record<QuestionType, number>;
  difficulty_percent: Record<QuestionDifficulty, number>;
  documents: DocumentReference[];
  focus_topic?: string;
  instructions?: string;
}

export interface GenerationRequestSummary {
  id: string;
  status: GenerationJobState;
  total_questions: number;
  attempts: number;
  created_at: string;
  started_at?: string;
  finished_at?: string;
  failure_code?: string;
  failure_detail?: string;
}

export type GenerationRequestStatusView = GenerationRequestSummary;

export interface QuestionSourceFragment {
  document_id: string;
  document_name: string;
  page_number: number;
  text: string;
  instruction_suspect?: boolean;
}

export interface DraftQuestion {
  id: string;
  position: number;
  type: QuestionType;
  difficulty: QuestionDifficulty;
  review_status: QuestionReviewStatus;
  statement: string;
  options?: string[];
  correct_option_index?: number;
  correct_answer?: boolean;
  expected_answer?: string;
  edited: boolean;
  generation_failed: boolean;
  failure_reasons?: string[];
  regenerations_used: number;
  regenerations_left: number;
  source: QuestionSourceFragment;
}

export interface DraftCounts {
  pending: number;
  approved: number;
  discarded: number;
}

export interface DraftView {
  generation_request_id: string;
  request_id?: string;
  version: number;
  status: DraftStatus;
  created_at?: string;
  approved_by: string | null;
  approved_at: string | null;
  counts: DraftCounts;
  questions: DraftQuestion[];
}

export interface QuestionEditionPayload {
  statement: string;
  options?: string[];
  correct_option_index?: number;
  correct_answer?: boolean;
  expected_answer?: string;
}

export interface QuestionActionResult {
  kind: 'ok' | 'fail' | 'info';
  message: string;
  problemDetail?: ProblemDetail;
}

export interface SetupLogEntry {
  id: string;
  message: string;
  kind: 'ok' | 'fail' | 'run';
  timestamp: string;
}

/** Detalle de error RFC 7807 (application/problem+json). */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  violations?: string[];
  pending_question_ids?: string[];
  affected_question_ids?: string[];
  limit?: number;
  retry_after?: number;
  retryAfter?: number;
  error?: string;
  function?: string;
  request_id?: string;
}

export interface ProviderCredentialItem {
  id?: string;
  providerKey: string;
  displayName: string;
  state: 'ACTIVE' | 'DISABLED';
  identity?: {
    id: string;
  };
}

export interface EvaluatorModelDeploymentItem {
  id: string;
  modelId: string;
  candidateSlot?: number;
}

export interface ModelAssignmentResponse {
  modelDeploymentId: string;
  functionName: string;
}
