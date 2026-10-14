import { describe, expect, it } from 'vitest';

import { matchMockRoute, resetMockRouterState } from './mock-router';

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
