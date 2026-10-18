import type { Uuid } from '../../../shared/models/api.models';

export type RubricState = 'DRAFT' | 'PUBLISHED' | 'SUPERSEDED';

export interface BehaviorAnchor {
  readonly behavior: string;
  readonly referenceScore: number;
  readonly example: string;
}

export interface RubricDimension {
  readonly key: string;
  readonly label: string;
  readonly criterion: string;
  readonly anchors: {
    readonly low: BehaviorAnchor;
    readonly medium: BehaviorAnchor;
    readonly high: BehaviorAnchor;
  };
  readonly weight: number;
}

export interface RubricSummary {
  readonly id: Uuid;
  readonly familyId: Uuid;
  readonly version: number;
  readonly name: string;
  readonly state: RubricState;
  readonly revision: number;
  readonly templateOriginVersionId?: Uuid;
}

export interface RubricVersion extends RubricSummary {
  readonly dimensions: readonly RubricDimension[];
}

export interface RubricTemplateSummary {
  readonly id: Uuid;
  readonly name: string;
  readonly description?: string;
}

export interface CreateRubricDraftRequest {
  /**
   * Plantilla institucional base del borrador. El backend exige este campo
   * (`CreateFromTemplateRequest.templateVersionId`, `@NotNull`): no existe
   * endpoint para crear una rúbrica en blanco sin plantilla.
   */
  readonly templateVersionId: Uuid;
  readonly name: string;
}

export interface UpdateRubricDimensionsRequest {
  /** Obligatorio: `RubricInputRequest.name` no admite blanco en el backend. */
  readonly name: string;
  readonly dimensions: readonly RubricDimension[];
}
