import { describe, expect, it } from 'vitest';

import {
  DEFAULT_MOCK_LATENCY_MS,
  MOCK_ROUTES,
  mockResponseHeaders,
  matchMockRoute,
  resetMockRouterState
} from './mock-router';
import {
  FIXTURE_RUN_FAILED_ID,
  FIXTURE_RUN_ID,
  FIXTURE_RUN_QUEUED_ID,
  FIXTURE_RUN_RUNNING_ID,
  FIXTURE_STALE_PREVIEW_TOKEN
} from './fixtures.calibration';

describe('mock router skill routes', () => {
  it('reads Golden Set batch IDs from the snake_case wire contract', () => {
    const response = matchMockRoute({
      method: 'POST',
      url: '/api/llm/courses/course-1/golden-sets/details:batch',
      body: { version_ids: ['set-1', 'set-2'] }
    });

    expect(response?.route).toBe('golden-sets.detailsBatch');
    expect((response?.body as { items: Array<{ id: string }> }).items.map((item) => item.id))
      .toEqual(['set-1', 'set-2']);
  });

  it('reads Golden Set batch IDs from camelCase and falls back to an empty list', () => {
    const camel = matchMockRoute({
      method: 'POST',
      url: '/api/llm/courses/course-1/golden-sets/details:batch',
      body: { versionIds: ['set-7'] }
    });
    expect((camel?.body as { items: Array<{ id: string }> }).items.map((item) => item.id)).toEqual(['set-7']);

    const empty = matchMockRoute({
      method: 'POST',
      url: '/api/llm/courses/course-1/golden-sets/details:batch'
    });
    expect((empty?.body as { items: unknown[] }).items).toEqual([]);
  });

  it('lists versioned budget policy history and accepts policy changes in MOCK', () => {
    resetMockRouterState();
    const initial = matchMockRoute({ method: 'GET', url: '/api/llm/admin/gateway/budget-policies' });
    expect(initial?.route).toBe('gateway.budget-policies.list');
    expect((initial?.body as Array<{ functionKey: string }>).map((policy) => policy.functionKey)).toEqual(['EVALUATOR', 'TUTOR']);
    const update = matchMockRoute({
      method: 'PUT',
      url: '/api/llm/admin/gateway/budget-policies/EVALUATOR',
      body: { maxCalls: 50, maxTokens: 5000, maxCostUsd: 1.123456, reason: 'Prueba de política' }
    });
    expect(update?.status).toBe(200);
    const history = matchMockRoute({ method: 'GET', url: '/api/llm/admin/gateway/budget-policies' });
    const policies = history?.body as Array<{ functionKey: string; maxCalls: number; effectiveTo: string | null }>;
    expect(policies.filter((policy) => policy.functionKey === 'EVALUATOR')).toHaveLength(2);
    expect(policies.find((policy) => policy.maxCalls === 50)?.effectiveTo).toBeNull();
  });

  it('responde 400 por motivo vacío y 422 por función no soportada', () => {
    expect(matchMockRoute({ method: 'PUT', url: '/admin/gateway/budget-policies/TUTOR', body: { reason: '' } })?.status).toBe(400);
    expect(matchMockRoute({ method: 'PUT', url: '/admin/gateway/budget-policies/MODERATOR', body: { reason: 'cambio' } })?.status).toBe(422);
  });

  it('keeps the course assignment endpoint separate from the catalog endpoint', () => {
    const catalog = matchMockRoute({ method: 'GET', url: '/api/llm/evaluator-skills' });
    const course = matchMockRoute({ method: 'GET', url: '/api/llm/courses/course-1/evaluator-skills' });

    expect(catalog?.route).toBe('skills.catalog');
    expect(course?.route).toBe('skills.course');
  });
});

describe('matchMockRoute', () => {
  it('devuelve la respuesta con la latencia por defecto cuando la ruta no la declara', () => {
    const response = matchMockRoute({ method: 'GET', url: '/courses/c1/golden-sets' });
    expect(response?.latencyMs).toBe(DEFAULT_MOCK_LATENCY_MS);
    expect(response?.method).toBe('GET');
    expect(response?.url).toBe('/courses/c1/golden-sets');
  });

  it('respeta la latencia declarada por la ruta de listado de calibraciones', () => {
    expect(matchMockRoute({ method: 'GET', url: '/courses/c1/calibrations' })?.latencyMs).toBe(20);
  });

  it('ignora el query string y el fragmento al matchear', () => {
    const response = matchMockRoute({ method: 'get', url: '/courses/c1/golden-sets?page=1#top' });
    expect(response?.route).toBe('golden-sets.list');
    expect(response?.url).toBe('/courses/c1/golden-sets?page=1#top');
  });

  it('devuelve null cuando ni el método ni la URL matchean', () => {
    expect(matchMockRoute({ method: 'DELETE', url: '/courses/c1/golden-sets' })).toBeNull();
    expect(matchMockRoute({ method: 'GET', url: '/ruta/desconocida' })).toBeNull();
  });

  it('expone la tabla de rutas y las cabeceras JSON', () => {
    expect(MOCK_ROUTES.length).toBeGreaterThan(0);
    expect(mockResponseHeaders()).toEqual({ 'Content-Type': 'application/json' });
  });
});

describe('matchMockRoute · tabla de rutas', () => {
  const cases: ReadonlyArray<readonly [string, string, unknown, string, number]> = [
    ['GET', '/courses/c1/calibrations', undefined, 'calibrations.list', 200],
    ['GET', '/courses/c1/calibrations/stability-groups', undefined, 'calibrations.stability-groups', 200],
    ['POST', '/courses/c1/calibrations', { rubricVersionId: 'r1', goldenSetVersionId: 'g1' }, 'calibrations.start', 202],
    ['POST', '/courses/c1/calibrations/run-1/activate-preview', undefined, 'calibrations.activate-preview', 200],
    ['POST', '/courses/c1/calibrations/run-1/activate', { previewToken: 'ok' }, 'calibrations.activate', 200],
    ['POST', '/courses/c1/calibrations/run-1/activate', { previewToken: FIXTURE_STALE_PREVIEW_TOKEN }, 'calibrations.activate', 409],
    ['GET', `/courses/c1/calibrations/${FIXTURE_RUN_FAILED_ID}/metrics`, undefined, 'calibrations.metrics', 200],
    ['GET', '/courses/c1/calibrations/run-9/metrics', undefined, 'calibrations.metrics', 200],
    ['GET', `/courses/c1/calibrations/${FIXTURE_RUN_ID}`, undefined, 'calibrations.get', 200],
    ['GET', '/courses/c1/calibrations/desconocida', undefined, 'calibrations.get', 404],
    ['GET', '/courses/c1/active-calibration', undefined, 'active-calibration.get', 404],
    ['GET', '/courses/c1/challenges', undefined, 'challenges.list', 200],
    ['GET', '/courses/c1/challenge-calibration-assignments', undefined, 'assignments.list', 200],
    ['GET', '/courses/c1/pending-evaluations', undefined, 'pending-evaluations.list', 200],
    ['GET', '/courses/c1/challenge-calibrations/ch1/reviews', undefined, 'challenge-calibrations.reviews', 200],
    ['GET', '/courses/c1/challenge-calibrations/ch1', undefined, 'challenge-calibrations.get', 200],
    ['PUT', '/courses/c1/challenge-calibrations/ch1/draft', {}, 'challenge-calibrations.draft', 200],
    ['POST', '/courses/c1/challenge-calibrations/ch1/rebase', {}, 'challenge-calibrations.rebase', 200],
    ['GET', '/courses/c1/golden-sets', undefined, 'golden-sets.list', 200],
    ['GET', '/courses/c1/golden-sets/gs-1', undefined, 'golden-sets.get', 200],
    ['POST', '/courses/c1/golden-sets', { name: 'x' }, 'golden-sets.create', 201],
    ['POST', '/courses/c1/golden-sets/gs-1/cases', {}, 'golden-sets.addCase', 201],
    ['POST', '/courses/c1/golden-sets/gs-1/publish', {}, 'golden-sets.publish', 200],
    ['GET', '/courses/c1/eligible-interactions', undefined, 'golden-sets.interactions', 200],
    ['POST', '/courses/c1/golden-set-imports', {}, 'golden-sets.import', 201],
    ['POST', '/courses/c1/golden-set-imports/b1/validate', {}, 'golden-sets.validateImport', 200],
    ['POST', '/courses/c1/golden-set-imports/b1/commit', {}, 'golden-sets.commitImport', 200],
    ['GET', '/courses/c1/rubrics', undefined, 'rubrics.list', 200],
    ['GET', '/courses/c1/rubrics/r1', undefined, 'rubrics.get', 200],
    ['GET', '/rubric-templates', undefined, 'rubrics.templates', 200],
    ['POST', '/courses/c1/rubrics', {}, 'rubrics.create', 201],
    ['PATCH', '/courses/c1/rubrics/r1', {}, 'rubrics.update', 200],
    ['POST', '/courses/c1/rubrics/r1/publish', {}, 'rubrics.publish', 200],
    ['POST', '/courses/c1/rubrics/r1/next-version', {}, 'rubrics.nextVersion', 201],
    ['GET', '/courses/c1/rubric-packs', undefined, 'rubric-packs.list', 200],
    ['GET', '/courses/c1/rubric-packs/p1', undefined, 'rubric-packs.get', 200],
    ['POST', '/courses/c1/rubric-packs', {}, 'rubric-packs.create', 201],
    ['PATCH', '/courses/c1/rubric-packs/p1', {}, 'rubric-packs.update', 200],
    ['POST', '/courses/c1/rubric-packs/p1/publish', {}, 'rubric-packs.publish', 200],
    ['POST', '/courses/c1/rubric-packs/p1/derive-golden-set', {}, 'rubric-packs.derive-golden-set', 201],
    ['POST', '/courses/c1/rubric-packs/p1/next-version', {}, 'rubric-packs.next-version', 201],
    ['DELETE', '/courses/c1/rubric-packs/p1', undefined, 'rubric-packs.retire', 204],
    ['GET', '/api/llm/evaluator-skills', undefined, 'skills.catalog', 200],
    ['GET', '/evaluator-skills', undefined, 'skills.catalog', 200],
    ['GET', '/evaluator-skills/s1/versions', undefined, 'skills.versions', 200],
    ['GET', '/evaluator-skill-versions/v1/content', undefined, 'skills.content', 200],
    ['GET', '/courses/c1/evaluator-skills', undefined, 'skills.course', 200],
    ['PUT', '/courses/c1/evaluator-skills', {}, 'skills.updateCourse', 200],
    ['POST', '/evaluator-skill-context/estimate', {}, 'skills.estimate', 200],
    ['GET', '/admin/evaluator-models', undefined, 'shadow-models.list', 200],
    ['GET', '/admin/evaluator-models/calibration-target', undefined, 'shadow-models.target', 200],
    ['POST', '/admin/evaluator-models/m1/select-for-calibration', {}, 'shadow-models.selectTarget', 200],
    ['GET', '/model-assignments/evaluator', undefined, 'shadow-models.assignment', 200],
    ['PUT', '/model-assignments/evaluator', {}, 'shadow-models.setAssignment', 200],
    ['GET', '/courses/c1/shadow-runs', undefined, 'shadow-models.shadowRuns', 200],
    ['POST', '/courses/c1/shadow-runs', {}, 'shadow-models.startShadowRun', 201],
    ['GET', '/admin/gateway/budget-policies', undefined, 'gateway.budget-policies.list', 200]
  ];

  it.each(cases)('%s %s → %s', (method, url, body, route, status) => {
    const response = matchMockRoute({ method, url, body: body as unknown });
    expect(response?.route).toBe(route);
    expect(response?.status).toBe(status);
  });
});

describe('matchMockRoute · progreso de calibraciones', () => {
  it('avanza una corrida QUEUED por estados deterministas y respeta los ids conocidos', () => {
    resetMockRouterState();
    expect(matchMockRoute({ method: 'GET', url: `/courses/c1/calibrations/${FIXTURE_RUN_QUEUED_ID}` })?.body)
      .toMatchObject({ state: 'QUEUED' });
    expect(matchMockRoute({ method: 'GET', url: `/courses/c1/calibrations/${FIXTURE_RUN_QUEUED_ID}` })?.body)
      .toMatchObject({ state: 'RUNNING' });
    expect(matchMockRoute({ method: 'GET', url: `/courses/c1/calibrations/${FIXTURE_RUN_QUEUED_ID}` })?.body)
      .toMatchObject({ state: 'PASSED' });
    expect(matchMockRoute({ method: 'GET', url: `/courses/c1/calibrations/${FIXTURE_RUN_FAILED_ID}` })?.body)
      .toMatchObject({ state: 'FAILED' });
    expect(matchMockRoute({ method: 'GET', url: `/courses/c1/calibrations/${FIXTURE_RUN_RUNNING_ID}` })?.body)
      .toMatchObject({ state: 'RUNNING' });
  });

  it('responde 422 al iniciar una corrida sin los ids requeridos', () => {
    expect(matchMockRoute({ method: 'POST', url: '/courses/c1/calibrations', body: { rubricVersionId: 'r1' } })?.status).toBe(422);
    expect(matchMockRoute({ method: 'POST', url: '/courses/c1/calibrations', body: null })?.status).toBe(422);
  });

  it('resetea el estado de las políticas de presupuesto al iniciar una corrida', () => {
    matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/EVALUATOR',
      body: { maxCalls: 1, maxTokens: 1, maxCostUsd: 0, reason: 'temporal' }
    });
    matchMockRoute({ method: 'POST', url: '/courses/c1/calibrations', body: { rubricVersionId: 'r1', goldenSetVersionId: 'g1' } });
    const list = matchMockRoute({ method: 'GET', url: '/admin/gateway/budget-policies' })?.body as Array<{ functionKey: string; maxCalls: number }>;
    expect(list.filter((policy) => policy.functionKey === 'EVALUATOR')).toHaveLength(1);
    expect(list.find((policy) => policy.functionKey === 'EVALUATOR')?.maxCalls).toBe(1000);
  });
});

describe('matchMockRoute · políticas de presupuesto', () => {
  it('rechaza con 400 una política sin motivo', () => {
    const response = matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/EVALUATOR',
      body: { maxCalls: 1, maxTokens: 1, maxCostUsd: 0 }
    });
    expect(response?.status).toBe(400);
    expect(response?.body).toMatchObject({ code: 'INVALID_REASON' });
  });

  it('rechaza un motivo demasiado largo con 400', () => {
    const longReason = 'a'.repeat(501);
    const response = matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/EVALUATOR',
      body: { maxCalls: 1, maxTokens: 1, maxCostUsd: 0, reason: longReason }
    });
    expect(response?.status).toBe(400);
    expect(response?.body).toMatchObject({ code: 'INVALID_REASON' });
  });

  it.each([
    ['maxCalls no entero', { maxCalls: 1.5, maxTokens: 10, maxCostUsd: 0, reason: 'ajuste' }],
    ['maxCalls negativo', { maxCalls: -1, maxTokens: 10, maxCostUsd: 0, reason: 'ajuste' }],
    ['maxTokens no entero', { maxCalls: 1, maxTokens: 1.5, maxCostUsd: 0, reason: 'ajuste' }],
    ['maxTokens negativo', { maxCalls: 1, maxTokens: -1, maxCostUsd: 0, reason: 'ajuste' }],
    ['maxCostUsd no numérico', { maxCalls: 1, maxTokens: 10, maxCostUsd: 'gratis', reason: 'ajuste' }],
    ['maxCostUsd infinito', { maxCalls: 1, maxTokens: 10, maxCostUsd: Infinity, reason: 'ajuste' }],
    ['maxCostUsd negativo', { maxCalls: 1, maxTokens: 10, maxCostUsd: -1, reason: 'ajuste' }],
    ['maxCostUsd con más de 6 decimales', { maxCalls: 1, maxTokens: 10, maxCostUsd: 1.1234567, reason: 'ajuste' }]
  ])('responde 422 ante %s', (_label, body) => {
    const response = matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/TUTOR',
      body
    });
    expect(response?.status).toBe(422);
  });

  it('actualiza EVALUATOR y TUTOR reemplazando la política vigente', () => {
    resetMockRouterState();
    const evaluate = matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/EVALUATOR',
      body: { maxCalls: 0, maxTokens: 0, maxCostUsd: 0, reason: '  pausa  ' }
    });
    expect(evaluate?.status).toBe(200);
    expect(evaluate?.body).toMatchObject({ functionKey: 'EVALUATOR', reason: 'pausa' });

    const tutor = matchMockRoute({
      method: 'PUT',
      url: '/admin/gateway/budget-policies/TUTOR',
      body: { maxCalls: 5, maxTokens: 500, maxCostUsd: 0.25, reason: 'ajuste' }
    });
    expect(tutor?.status).toBe(200);
    const history = matchMockRoute({ method: 'GET', url: '/admin/gateway/budget-policies' })?.body as Array<{ functionKey: string; effectiveTo: string | null }>;
    expect(history.filter((policy) => policy.functionKey === 'TUTOR' && policy.effectiveTo === null)).toHaveLength(1);
  });
});

describe('matchMockRoute · credenciales y despliegues de proveedor', () => {
  it('exige providerKey, displayName y secrets.apiKey', () => {
    expect(matchMockRoute({ method: 'POST', url: '/admin/provider-credentials', body: { displayName: 'x', secrets: { apiKey: 'k' } } })?.status).toBe(422);
    expect(matchMockRoute({ method: 'POST', url: '/admin/provider-credentials', body: { providerKey: 'gemini', secrets: { apiKey: 'k' } } })?.status).toBe(422);
    expect(matchMockRoute({ method: 'POST', url: '/admin/provider-credentials', body: { providerKey: 'gemini', displayName: 'x' } })?.status).toBe(422);
  });

  it('enmascara la api key conservando los últimos cuatro caracteres', () => {
    const response = matchMockRoute({
      method: 'POST',
      url: '/admin/provider-credentials',
      body: { providerKey: 'gemini', displayName: 'Gemini Demo', secrets: { apiKey: 'abcdef123456' } }
    });
    expect(response?.status).toBe(201);
    expect(response?.body).toMatchObject({ providerKey: 'gemini', displayName: 'Gemini Demo', mask: '••••3456' });
  });

  it('exige modelId al crear un despliegue y usa el id de credencial del path', () => {
    expect(matchMockRoute({ method: 'POST', url: '/admin/provider-credentials/cred-1/deployments', body: {} })?.status).toBe(422);
    const response = matchMockRoute({
      method: 'POST',
      url: '/admin/provider-credentials/cred-1/deployments',
      body: { modelId: 'gemini-2.5-flash' }
    });
    expect(response?.status).toBe(201);
    expect(response?.body).toMatchObject({ credentialId: 'cred-1', modelId: 'gemini-2.5-flash' });
  });
});
