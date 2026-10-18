import type { Uuid } from '../../../shared/models/api.models';

/**
 * Visibilidad de una plantilla de evaluación comunitaria.
 * Corresponde fielmente a ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility.
 */
export type PresetVisibility = 'PUBLIC' | 'PRIVATE' | 'COURSE';

/**
 * Ancla conductual deserializada de un snapshot o respuesta de rúbrica.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetAnchorResponse.
 */
export interface PresetBehaviorAnchor {
  readonly behavior: string;
  readonly referenceScore: number;
  readonly example?: string;
}

/**
 * Tríada canónica de anclas conductuales (low, medium, high).
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetAnchorsResponse.
 */
export interface PresetAnchors {
  readonly low: PresetBehaviorAnchor;
  readonly medium: PresetBehaviorAnchor;
  readonly high: PresetBehaviorAnchor;
}

/**
 * Dimensión pedagógica en un preset o rúbrica clonada.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetDimensionResponse.
 */
export interface PresetDimension {
  readonly key: string;
  readonly label: string;
  readonly criterion: string;
  readonly anchors: PresetAnchors;
  readonly weight: number;
}

/**
 * Resumen liviano de preset retornado en listados paginados.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetSummaryResponse.
 */
export interface PresetSummary {
  readonly id: Uuid;
  readonly title: string;
  readonly authorName: string;
  readonly visibility: PresetVisibility;
  readonly dimensionCount: number;
  readonly goldenSetCaseCount: number;
  readonly createdAt: string;
}

/**
 * Página de presets devuelta por GET /api/llm/evaluation-presets.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetPageResponse.
 */
export interface PresetPage {
  readonly items: readonly PresetSummary[];
  readonly total: number;
  readonly page: number;
  readonly size: number;
}

/**
 * Snapshot estructurado de la rúbrica asociada al preset.
 */
export interface RubricSnapshotData {
  readonly kind?: string;
  readonly name?: string;
  readonly userPrompt?: string;
  readonly dimensions?: readonly PresetDimension[];
  readonly [key: string]: unknown;
}

/**
 * Mensaje de interacción en la transcripción de un caso del Golden Set.
 * Alineado con la convención unificada STUDENT / TUTOR.
 */
export interface GoldenSetTranscriptMessage {
  readonly role: 'STUDENT' | 'TUTOR' | string;
  readonly content: string;
}

/**
 * Caso individual dentro del snapshot del Golden Set.
 */
export interface GoldenSetCaseSnapshot {
  readonly id?: string;
  readonly order?: number;
  readonly transcript: readonly GoldenSetTranscriptMessage[];
  readonly challengeContext?: string;
  readonly referenceScores?: Readonly<Record<string, number>>;
  readonly scoreJustifications?: Readonly<Record<string, string>>;
}

/**
 * Snapshot estructurado del Golden Set asociado al preset.
 */
export interface GoldenSetSnapshotData {
  readonly name?: string;
  readonly cases?: readonly GoldenSetCaseSnapshot[];
  readonly [key: string]: unknown;
}

/**
 * Detalle completo de un preset para vista de inspección y clonado.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetDetailResponse.
 */
export interface PresetDetail {
  readonly id: Uuid;
  readonly title: string;
  readonly description: string;
  readonly authorUserId: Uuid;
  readonly authorName: string;
  readonly visibility: PresetVisibility;
  readonly courseId?: Uuid | null;
  readonly rubricSnapshot: RubricSnapshotData;
  readonly suggestedUserPrompt?: string | null;
  readonly goldenSetSnapshot?: GoldenSetSnapshotData | null;
  readonly createdAt: string;
}

/**
 * Payload para publicar una nueva plantilla comunitaria.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.PublishPresetRequest.
 */
export interface PublishPresetRequest {
  readonly title: string;
  readonly description: string;
  readonly authorName: string;
  readonly visibility: PresetVisibility;
  readonly courseId?: Uuid | null;
  readonly sourceRubricVersionId: Uuid;
  readonly sourceGoldenSetVersionId?: Uuid | null;
}

/**
 * Respuesta del backend al clonar un preset a un curso.
 * Corresponde a ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.ClonedRubricResponse.
 */
export interface ClonedRubricResult {
  readonly id: Uuid;
  readonly familyId: Uuid;
  readonly version: number;
  readonly name: string;
  readonly state: string;
  readonly revision: number;
  readonly rubricKind: string;
  readonly userPrompt?: string;
  readonly customDimensions: readonly PresetDimension[];
}

/**
 * Contratos de transporte Wire para compatibilidad explícita en caso de uso sin interceptor.
 */
export interface PresetSummaryWire {
  readonly id: string;
  readonly title: string;
  readonly authorName?: string;
  readonly author_name: string;
  readonly visibility: PresetVisibility;
  readonly dimensionCount?: number;
  readonly dimension_count: number;
  readonly goldenSetCaseCount?: number;
  readonly golden_set_case_count: number;
  readonly createdAt?: string;
  readonly created_at: string;
}

export interface PresetPageWire {
  readonly items: readonly PresetSummaryWire[];
  readonly total: number;
  readonly page: number;
  readonly size: number;
}

export interface PresetAnchorWire {
  readonly behavior: string;
  readonly referenceScore?: number;
  readonly reference_score: number;
  readonly example?: string;
}

export interface PresetAnchorsWire {
  readonly low: PresetAnchorWire;
  readonly medium: PresetAnchorWire;
  readonly high: PresetAnchorWire;
}

export interface PresetDimensionWire {
  readonly key: string;
  readonly label: string;
  readonly criterion: string;
  readonly anchors: PresetAnchorsWire;
  readonly weight: number;
}

export interface PresetDetailWire {
  readonly id: string;
  readonly title: string;
  readonly description: string;
  readonly authorUserId?: string;
  readonly author_user_id: string;
  readonly authorName?: string;
  readonly author_name: string;
  readonly visibility: PresetVisibility;
  readonly courseId?: string | null;
  readonly course_id?: string | null;
  readonly rubricSnapshot?: Record<string, unknown>;
  readonly rubric_snapshot: Record<string, unknown>;
  readonly suggestedUserPrompt?: string | null;
  readonly suggested_user_prompt?: string | null;
  readonly goldenSetSnapshot?: Record<string, unknown> | null;
  readonly golden_set_snapshot?: Record<string, unknown> | null;
  readonly createdAt?: string;
  readonly created_at: string;
}

export interface ClonedRubricWire {
  readonly id: string;
  readonly familyId?: string;
  readonly family_id: string;
  readonly version: number;
  readonly name: string;
  readonly state: string;
  readonly revision: number;
  readonly rubricKind?: string;
  readonly rubric_kind: string;
  readonly userPrompt?: string;
  readonly user_prompt?: string;
  readonly customDimensions?: readonly PresetDimensionWire[];
  readonly custom_dimensions?: readonly PresetDimensionWire[];
}
