import type { Uuid } from '../../../shared/models/api.models';
import type { RubricDimension, RubricState } from '../../rubrics/models/rubric.models';

export interface RubricPack extends Omit<RubricDimension, 'key'> {
  readonly key: string;
}

export interface RubricPackVersion {
  readonly id: Uuid;
  readonly familyId: Uuid;
  readonly version: number;
  readonly name: string;
  readonly state: RubricState;
  readonly revision: number;
  readonly dimensions: readonly RubricPack[];
}

export interface RubricPackInput {
  readonly name: string;
  readonly dimensions: readonly RubricPack[];
}
