import type { Uuid } from '../../../shared/models/api.models';

export interface AdminDraftMetadata {
  readonly draftId: string;
  readonly courseId: string;
  readonly challengeId: string | null;
  readonly targetType: string;
  readonly revision: number;
  readonly state: string;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface AdminDraftPage {
  readonly items: readonly AdminDraftMetadata[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
}

export interface CalibrationAuditItem {
  readonly eventId: string;
  readonly courseId: string | null;
  readonly challengeId: string | null;
  readonly calibrationRunId: string | null;
  readonly actorId: string;
  readonly actorRole: string;
  readonly action: string;
  readonly reasonCode: string;
  readonly requestId: string;
  readonly traceparent: string | null;
  readonly details: Readonly<Record<string, string>>;
  readonly occurredAt: string;
}

export interface CalibrationAuditPage {
  readonly items: readonly CalibrationAuditItem[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
}

export interface AdminAuditQuery {
  readonly reason: string;
  readonly from?: string;
  readonly to?: string;
  readonly action?: string;
  readonly page: number;
  readonly size: number;
}

export interface InstitutionalProfile {
  readonly goldenSetVersionId: Uuid;
  readonly rubricVersionId: Uuid;
  readonly configuredAt?: string;
}

export interface ConfigureInstitutionalProfileRequest {
  readonly golden_set_version_id: Uuid;
  readonly rubric_version_id: Uuid;
}

export interface InstitutionalCalibrationRun {
  readonly id: Uuid;
  readonly courseId?: Uuid | null;
  readonly stage: string;
  readonly state: string;
  readonly progress: number;
  readonly rubricVersionId?: Uuid;
  readonly goldenSetVersionId?: Uuid;
  readonly modelDeploymentId?: Uuid;
  readonly maeFinal?: number | null;
  readonly maxIndividualError?: number | null;
  readonly reason?: string | null;
  readonly createdAt: string;
  readonly finishedAt?: string | null;
  readonly failureCode?: string | null;
  readonly failureDetail?: string | null;
  readonly expirationReason?: string | null;
}

export interface InstitutionalRunDetail {
  readonly run: InstitutionalCalibrationRun;
  readonly dimensionErrors: Readonly<Record<string, number>>;
}

export interface CalibrationVerificationPolicy {
  readonly policyId?: Uuid;
  readonly courseCohortId: Uuid;
  readonly enabled: boolean;
  readonly intervalSeconds: number;
  readonly nextDueAt?: string | null;
  readonly lastRunAt?: string | null;
  readonly updatedByUserId?: Uuid | null;
  readonly updatedAt: string;
}

export interface UpdateVerificationPolicyRequest {
  readonly course_cohort_id: Uuid;
  readonly enabled: boolean;
  readonly interval_seconds: number;
  readonly reason?: string;
}

export type GatewayModelFunction = 'TUTOR' | 'EVALUATOR' | 'MODERATOR' | 'GENERATOR' | 'EMBEDDING' | string;

export type GatewayCallOutcome =
  | 'OK'
  | 'TIMEOUT'
  | 'INVALID_RESPONSE'
  | 'PROVIDER_ERROR'
  | 'BREAKER_OPEN'
  | 'BUDGET_EXCEEDED'
  | string;

export interface GatewayUsageSummary {
  readonly function: GatewayModelFunction;
  readonly calls: number;
  readonly errors: number;
  readonly inputTokens: number;
  readonly outputTokens: number;
  readonly costUsd: number;
  readonly avgLatencyMs: number;
}

export interface GatewayBudgetLimit {
  readonly maxCalls: number;
  readonly maxCostUsd: number;
}

export interface GatewayBudgetSnapshot {
  readonly function: GatewayModelFunction;
  readonly period: string;
  readonly calls: number;
  readonly costUsd: number;
  readonly limit: GatewayBudgetLimit;
}

export interface GatewayUsageReport {
  readonly byFunction: readonly GatewayUsageSummary[];
  readonly budgets: readonly GatewayBudgetSnapshot[];
}

export interface GatewayCallRecord {
  readonly at: string;
  readonly function: GatewayModelFunction;
  readonly provider: string;
  readonly model: string;
  readonly latencyMs: number;
  readonly outcome: GatewayCallOutcome;
  readonly inputTokens: number;
  readonly outputTokens: number;
  readonly costUsd: number;
  readonly attempts: number;
}

export type GatewayBudgetFunction = 'EVALUATOR' | 'TUTOR';

export interface GatewayBudgetPolicy {
  readonly policyId: string;
  readonly functionKey: GatewayBudgetFunction;
  readonly periodKind: 'UTC_DAY';
  readonly maxCalls: number;
  readonly maxTokens: number;
  readonly maxCostUsd: number;
  readonly effectiveFrom: string;
  readonly effectiveTo: string | null;
  readonly changedByUserId: string | null;
  readonly reason: string;
}

export interface UpdateGatewayBudgetPolicyRequest {
  readonly maxCalls: number;
  readonly maxTokens: number;
  readonly maxCostUsd: number;
  readonly reason: string;
}
