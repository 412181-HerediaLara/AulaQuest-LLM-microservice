import type {
  CourseGoldenSetView,
  EligibleInteraction,
  GoldenSetDetail,
  ImportBatch
} from '../../features/golden-sets/models/golden-set.models';

export const MOCK_GOLDEN_SETS: readonly CourseGoldenSetView[] = [
  {
    id: '1c9a5934-b0a6-495c-8a21-1be32a7e2468',
    familyId: 'ff0626de-550c-4d9c-9785-2658d0d40d52',
    name: 'Golden Set · Distribución equilibrada',
    version: 1,
    state: 'PUBLISHED',
    cases: [
      { id: '4aa501ee-0efb-4db2-9f7c-a67b09efc554', order: 0, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '03828978-c6f7-4aec-8a2f-c023fda4c33a', order: 1, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '3eebd4b4-24e7-45dc-81f7-e3032f99b760', order: 2, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '4066df5f-d42b-4070-aec9-3d277f098c73', order: 3, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: 'aadbe32f-fec8-499a-9af6-3e5b2fc0aac2', order: 4, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' }
    ],
    createdAt: '2026-09-12T14:30:00Z',
    createdByUserId: '11111111-1111-1111-1111-111111111111'
  },
  {
    id: '5a825fab-ba62-4d4e-8542-24a24259bdf9',
    familyId: 'b3de19b7-db69-46ed-8e60-d8314fcc7088',
    name: 'Golden Set · Predominio excelente',
    version: 1,
    state: 'PUBLISHED',
    cases: [
      { id: '108874f0-dd39-4956-bb82-4065338dd674', order: 0, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '56767ee1-2302-46eb-9722-4e160a5b7b44', order: 1, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '64d7ce3e-8cc9-47b3-b060-26bbce6bf8e5', order: 2, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '869147b0-6f46-426e-a38b-e497f572eca9', order: 3, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' },
      { id: '04fbbc2a-c3f8-4a77-a916-34220b2cad2b', order: 4, author: '11111111-1111-1111-1111-111111111111', reviewState: 'DRAFT' }
    ],
    createdAt: '2026-09-28T09:05:00Z',
    createdByUserId: '22222222-2222-2222-2222-222222222222'
  }
];

export const MOCK_GOLDEN_SET_DETAIL: GoldenSetDetail = {
  id: '1c9a5934-b0a6-495c-8a21-1be32a7e2468',
  familyId: 'ff0626de-550c-4d9c-9785-2658d0d40d52',
  name: 'Golden Set · Distribución equilibrada',
  version: 1,
  state: 'PUBLISHED',
  cases: [
    {
      id: '4aa501ee-0efb-4db2-9f7c-a67b09efc554',
      order: 0,
      author: '11111111-1111-1111-1111-111111111111',
      reviewState: 'DRAFT',
      source: 'workbench-seed',
      transcript: [
        { role: 'STUDENT', content: 'Presento mi hipótesis, el error observado y una prueba de borde.' },
        { role: 'TUTOR', content: 'Ofrezco una pista conceptual sin resolver el ejercicio.' }
      ],
      challengeContext: { challenge: 'Caso demo 1' },
      referenceScores: { AUTONOMY: 90, CLARITY: 90, COMPLIANCE: 90, EFFICIENCY: 90, PROGRESSION: 90 }
    }
  ]
};

export const MOCK_ELIGIBLE_INTERACTIONS: readonly EligibleInteraction[] = [
  {
    interactionId: 'e1000000-0000-0000-0000-000000000001',
    interactionSummary: '¿Cómo puedo evitar el StackOverflowError en la recursión sin memorización?',
    challengeId: '44444444-4444-4444-4444-444444444441',
    challengeName: 'Recursión y casos borde'
  }
];

export const MOCK_IMPORT_BATCH: ImportBatch = {
  id: 'b1000000-0000-0000-0000-000000000001',
  goldenSetVersionId: '1c9a5934-b0a6-495c-8a21-1be32a7e2468',
  format: 'JSON',
  state: 'READY',
  rows: 5
};
