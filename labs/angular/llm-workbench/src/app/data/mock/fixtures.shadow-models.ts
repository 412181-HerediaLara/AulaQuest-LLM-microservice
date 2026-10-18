import type { ModelDeployment, ProviderCredentialSummary, ShadowRun } from '../../features/shadow-models/models/shadow-models.models';

export const MOCK_MODEL_DEPLOYMENTS: readonly ModelDeployment[] = [
  {
    id: 'f98dfc2c-ebc4-499e-a3ce-7e74b9db6e47',
    credentialId: '543f5847-e992-4dea-abf8-710f1a0cfb9c',
    providerKey: 'fake',
    credentialName: 'Fake (modo de prueba, sembrado)',
    modelId: 'fake-evaluator-v1',
    state: 'ENABLED',
    evaluatorState: 'CANDIDATE',
    calibrationTarget: true,
    createdAt: '2026-10-04T12:00:00Z'
  },
  {
    id: '8e5a8125-5f0a-4e61-b4ab-4be0dd5ef775',
    credentialId: '543f5847-e992-4dea-abf8-710f1a0cfb9c',
    providerKey: 'fake',
    credentialName: 'Fake (modo de prueba, sembrado)',
    modelId: 'fake-socratic-v1',
    state: 'ENABLED',
    evaluatorState: 'CANDIDATE',
    calibrationTarget: false,
    createdAt: '2026-10-04T12:00:00Z'
  }
];

export const MOCK_PROVIDER_CREDENTIAL: ProviderCredentialSummary = {
  id: 'a1b2c3d4-0000-4000-8000-0000000000c1',
  providerKey: 'groq',
  displayName: 'Groq Personal',
  mask: '••••0000',
  state: 'ACTIVE',
  createdAt: '2026-10-05T10:00:00Z'
};

export const MOCK_NEW_DEPLOYMENT: ModelDeployment = {
  id: 'b2c3d4e5-0000-4000-8000-0000000000d1',
  credentialId: MOCK_PROVIDER_CREDENTIAL.id,
  providerKey: 'groq',
  credentialName: 'Groq Personal',
  modelId: 'llama-3.3-70b-versatile',
  state: 'ENABLED',
  evaluatorState: 'CANDIDATE',
  calibrationTarget: false,
  createdAt: '2026-10-05T10:00:05Z'
};

export const MOCK_SHADOW_RUNS: readonly ShadowRun[] = [
  {
    id: '4a1b2c3d-0000-4000-8000-000000000001',
    courseId: '22222222-2222-2222-2222-222222222222',
    baselineRubricVersionId: '11111111-1111-4111-8111-111111111111',
    candidateRubricVersionId: '33333333-3333-4333-8333-333333333333',
    source: 'TUTOR_CONVERSATIONS',
    goldenSetVersionId: null,
    sampleSize: 12,
    divergenceThreshold: 10,
    state: 'COMPLETED',
    progress: 100,
    summary: {
      totalCases: 12,
      comparedCases: 12,
      failedCases: 0,
      mae: 6.5,
      bias: 1.5,
      maxDivergence: 8,
      shareOverThreshold: 0.25,
      baselineMaeVsHuman: null,
      candidateMaeVsHuman: null,
      mostDivergent: [
        {
          sourceRef: 'attempt-0001',
          baselineFinal: 70,
          candidateFinal: 78,
          delta: 8
        }
      ],
      recommendation: 'REVIEW'
    },
    failureCode: null,
    createdByUserId: '55555555-5555-4555-8555-555555555555',
    createdAt: '2026-10-04T14:00:00Z',
    startedAt: '2026-10-04T14:00:05Z',
    finishedAt: '2026-10-04T14:05:00Z'
  }
];
