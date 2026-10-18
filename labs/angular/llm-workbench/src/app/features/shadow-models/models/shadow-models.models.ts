import type { IsoDateTime, Uuid } from '../../../shared/models/api.models';

export type EvaluatorDeploymentState = 'CANDIDATE' | 'ACTIVE' | 'DISABLED';

export interface ModelDeployment {
  readonly id: Uuid;
  readonly credentialId?: Uuid;
  readonly providerKey: string;
  readonly credentialName?: string;
  readonly modelId: string;
  readonly state: string;
  readonly evaluatorState: EvaluatorDeploymentState;
  readonly calibrationTarget: boolean;
  readonly createdAt: IsoDateTime;
  readonly candidateSlot?: number | null;
  readonly chatVerifiedAt?: IsoDateTime | null;
  readonly capabilities?: Readonly<Record<string, string>>;
}

export interface FunctionAssignment {
  readonly modelDeploymentId: Uuid;
}

/**
 * Descriptor de un proveedor instalado (`GET /admin/providers`).
 *
 * No todos los adaptadores requieren secreto: `fake`/`onnx-local` declaran
 * cero `credentialFields`. La UI debe renderizar el formulario a partir de
 * estos campos, no asumir `apiKey` fijo.
 */
export interface ProviderDescriptor {
  readonly key: string;
  readonly displayName: string;
  readonly adapterVersion: string;
  readonly credentialFields: readonly ProviderCredentialField[];
  readonly capabilities: ProviderCapabilities;
}

export interface ProviderCredentialField {
  readonly key: string;
  readonly label: string;
  readonly required: boolean;
  readonly secret: boolean;
  readonly hint?: string;
}

/**
 * Capacidades del proveedor devueltas en `ProviderCapabilitiesResponse`
 * (`model_discovery`, `streaming`, `structured_json`, `seed`, `temperature`,
 * `top_p`, `top_k`, `provider_fingerprint`).
 */
export interface ProviderCapabilities {
  readonly modelDiscovery: boolean;
  readonly streaming: boolean;
  readonly structuredJson: boolean;
  readonly seed: boolean;
  readonly temperature: boolean;
  readonly topP: boolean;
  readonly topK: boolean;
  readonly providerFingerprint: boolean;
  /** Flags legacy conservados opcionalmente para retrocompatibilidad con tests/mocks. */
  readonly chat?: boolean;
  readonly embeddings?: boolean;
}

/** Modelo descubierto vía `POST /admin/provider-credentials/{id}/discover-models` (`ModelDescriptorResponse`). */
export interface DiscoveredModel {
  readonly modelId: string;
  readonly displayName?: string;
  readonly revision?: string | null;
  readonly capabilities?: ProviderCapabilities;
  readonly metadata?: Readonly<Record<string, unknown>>;
}

/**
 * Alta de credencial de proveedor (`ProviderCredentialInput` del backend).
 *
 * `configuration`/`secrets` son mapas libres de string→string: sus claves
 * dependen de `ProviderDescriptor.credentialFields`, no son fijas como
 * `apiKey`. Un adaptador sin campos de credencial (`fake`, `onnx-local`)
 * puede enviar ambos mapas vacíos.
 */
export interface CreateProviderCredentialRequest {
  readonly providerKey: string;
  readonly displayName: string;
  readonly configuration: Record<string, string>;
  readonly secrets: Record<string, string>;
}

/** Resumen de credencial devuelto por el backend (`CredentialSummaryResponse`), con la API Key enmascarada. */
export interface ProviderCredentialSummary {
  readonly id: Uuid;
  readonly providerKey: string;
  readonly displayName: string;
  readonly mask: string;
  readonly state: string;
  readonly createdAt: IsoDateTime;
  readonly configuration?: Readonly<Record<string, string>>;
}

/** Alta de despliegue de modelo sobre una credencial (`ModelSelection`). */
export interface CreateModelDeploymentRequest {
  readonly modelId: string;
  readonly slot?: number;
}

/** Respuesta de `POST /admin/provider-credentials/{id}/test-model`. */
export interface TestModelResponse {
  readonly text: string;
  readonly inputTokens: number;
  readonly outputTokens: number;
}

/** URL base sugerida para un proveedor compatible con la API de OpenAI. */
export interface BaseUrlPreset {
  readonly label: string;
  readonly url: string;
}

/** Valores del formulario del diálogo de registro de proveedor/modelo. */
export interface RegisterModelFormValue {
  readonly providerKey: string;
  readonly displayName: string;
  readonly apiKey: string;
  readonly modelId: string;
  readonly slot?: number;
}

/** Fuente de transcripciones sobre la que se reproduce una corrida shadow (E-31). */
export type ShadowRunSource = 'GOLDEN_SET' | 'TUTOR_CONVERSATIONS';

/** Estados de una corrida shadow, alineados a `shadow_runs.state` (V37). */
export type ShadowRunState = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED';

/** Motivos de fallo terminal de una corrida shadow (`shadow_runs.failure_code`). */
export type ShadowFailureCode =
  | 'NO_SAMPLES'
  | 'INVALID_RUBRIC'
  | 'SHADOW_EXECUTION_FAILED';

/** Consejo informativo del backend; nunca activa nada por sí solo. */
export type ShadowRecommendation =
  | 'PROCEED_TO_CALIBRATION'
  | 'REVIEW'
  | 'INSUFFICIENT_DATA';

/** Caso que más divergió entre la rúbrica candidata y la baseline. */
export interface ShadowDivergentCase {
  readonly sourceRef: string;
  readonly baselineFinal: number;
  readonly candidateFinal: number;
  readonly delta: number;
}

/** Comparación candidata vs. baseline agregada (`shadow_runs.summary`, JSONB). */
export interface ShadowSummary {
  readonly totalCases: number;
  readonly comparedCases: number;
  readonly failedCases: number;
  readonly mae: number;
  readonly bias: number;
  readonly maxDivergence: number;
  readonly shareOverThreshold: number;
  readonly baselineMaeVsHuman: number | null;
  readonly candidateMaeVsHuman: number | null;
  readonly mostDivergent: readonly ShadowDivergentCase[];
  readonly recommendation: ShadowRecommendation;
}

/**
 * Corrida de shadow del evaluador por replay de rúbricas (E-31).
 *
 * Espeja `shadow_runs` (V37) y `ShadowRun` del OpenAPI: compara una
 * `rubric_version` candidata contra la baseline activa del curso descartando la
 * salida. No compara modelos ni emite scores reales.
 */
export interface ShadowRun {
  readonly id: Uuid;
  readonly courseId: Uuid;
  readonly baselineRubricVersionId: Uuid;
  readonly candidateRubricVersionId: Uuid;
  readonly source: ShadowRunSource;
  readonly goldenSetVersionId: Uuid | null;
  readonly sampleSize: number;
  readonly divergenceThreshold: number;
  readonly state: ShadowRunState;
  readonly progress: number;
  readonly summary: ShadowSummary | null;
  readonly failureCode: ShadowFailureCode | null;
  readonly createdByUserId: Uuid;
  readonly createdAt: IsoDateTime;
  readonly startedAt: IsoDateTime | null;
  readonly finishedAt: IsoDateTime | null;
}

/** Alta de corrida shadow (`CreateShadowRunRequest` del OpenAPI). */
export interface StartShadowRunRequest {
  readonly candidateRubricVersionId: Uuid;
  readonly source: ShadowRunSource;
  readonly goldenSetVersionId?: Uuid;
  readonly sampleSize?: number;
  readonly divergenceThreshold?: number;
}
