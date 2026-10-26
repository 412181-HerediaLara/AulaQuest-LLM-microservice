import type { RubricPackVersion } from '../../features/rubric-packs/models/rubric-pack.models';
import { MOCK_RUBRIC_VERSION } from './fixtures.rubrics';

export const MOCK_RUBRIC_PACK: RubricPackVersion = {
  id: 'e65f0ff8-20bb-4dee-ac03-ba9e9794c725',
  familyId: '33ed5d90-ba09-44d7-97c8-c644aaeec658',
  version: 1,
  name: 'Acompañamiento técnico',
  state: 'DRAFT',
  revision: 1,
  dimensions: MOCK_RUBRIC_VERSION.dimensions.map((dimension) => ({
    ...dimension,
    key: dimension.key.toLowerCase()
  }))
};

export const MOCK_RUBRIC_PACKS: readonly RubricPackVersion[] = [MOCK_RUBRIC_PACK];
