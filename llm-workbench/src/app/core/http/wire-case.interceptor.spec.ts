import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wireCaseInterceptor } from './wire-case.interceptor';

// Muestra versionada de `docs/contracts/examples/consumo-ia/course-budget.json`.
const COURSE_BUDGET_CONTRACT_EXAMPLE = {
  course_cohort_id: 'c0a80101-0000-4000-8000-000000000001',
  total_usd: '10.0000',
  allocated_usd: '6.4000',
  available_usd: '3.6000',
  consumed_usd: '1.4500',
  version: 3,
  enforcement: 'INFORMATIVE',
  updated_by: '3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11',
  updated_at: '2026-10-10T13:50:00Z'
};

describe('wireCaseInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([wireCaseInterceptor])),
        provideHttpClientTesting()
      ]
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('convierte el body saliente de camelCase a snake_case', () => {
    http.post('/api/llm/courses/c1/golden-sets/v1/cases', {
      referenceScores: { AUTONOMY: 80, CLARITY: 90 },
      challengeContext: { challenge: 'demo' }
    }).subscribe();

    const req = controller.expectOne('/api/llm/courses/c1/golden-sets/v1/cases');
    expect(req.request.body).toEqual({
      reference_scores: { AUTONOMY: 80, CLARITY: 90 },
      challengeContext: { challenge: 'demo' }
    });
    req.flush({});
  });

  it('convierte el body entrante de snake_case a camelCase', () => {
    let received: unknown;
    http.get('/api/llm/courses/c1/rubrics/v1').subscribe((body) => {
      received = body;
    });

    const req = controller.expectOne('/api/llm/courses/c1/rubrics/v1');
    req.flush({ family_id: 'f1', template_origin_version_id: 't1', name: 'Rúbrica' });

    expect(received).toEqual({ familyId: 'f1', templateOriginVersionId: 't1', name: 'Rúbrica' });
  });

  it('convierte una respuesta de ejemplo versionada en docs/contracts', () => {
    let received: unknown;
    http.get('/api/llm/courses/c1/budget').subscribe((body) => { received = body; });

    controller.expectOne('/api/llm/courses/c1/budget').flush(COURSE_BUDGET_CONTRACT_EXAMPLE);

    expect(received).toEqual({
      courseCohortId: 'c0a80101-0000-4000-8000-000000000001',
      totalUsd: '10.0000',
      allocatedUsd: '6.4000',
      availableUsd: '3.6000',
      consumedUsd: '1.4500',
      version: 3,
      enforcement: 'INFORMATIVE',
      updatedBy: '3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11',
      updatedAt: '2026-10-10T13:50:00Z'
    });
  });

  it('no modifica claves en MAYÚSCULAS sin guion bajo (dimensiones de dominio)', () => {
    http.post('/api/llm/courses/c1/golden-sets/v1/cases', {
      referenceScores: { AUTONOMY: 80, CLARITY: 90, PROGRESSION: 70, COMPLIANCE: 95, EFFICIENCY: 60 }
    }).subscribe();

    const req = controller.expectOne('/api/llm/courses/c1/golden-sets/v1/cases');
    const body = req.request.body as { reference_scores: Record<string, number> };
    expect(Object.keys(body.reference_scores)).toEqual([
      'AUTONOMY',
      'CLARITY',
      'PROGRESSION',
      'COMPLIANCE',
      'EFFICIENCY'
    ]);
    req.flush({});
  });

  it('preserva claves snake_case y camelCase en mapas de dominio en ambos sentidos', () => {
    let received: unknown;
    http.post('/api/llm/courses/c1/golden-sets/v1/cases', {
      referenceScores: { dimension_1: 81, criticalThinking: 74 },
      scoreJustifications: { dimension_1: 'evidencia' },
      components: { tutoria_socratica: 0.8 },
      metadata: { clarity_score: 90 }
    }).subscribe((body) => { received = body; });

    const req = controller.expectOne('/api/llm/courses/c1/golden-sets/v1/cases');
    expect(req.request.body).toEqual({
      reference_scores: { dimension_1: 81, criticalThinking: 74 },
      score_justifications: { dimension_1: 'evidencia' },
      components: { tutoria_socratica: 0.8 },
      metadata: { clarity_score: 90 }
    });
    req.flush({
      reference_scores: { dimension_1: 81, criticalThinking: 74 },
      score_justifications: { dimension_1: 'evidencia' },
      components: { tutoria_socratica: 0.8 },
      metadata: { clarity_score: 90 }
    });
    expect(received).toEqual({
      referenceScores: { dimension_1: 81, criticalThinking: 74 },
      scoreJustifications: { dimension_1: 'evidencia' },
      components: { tutoria_socratica: 0.8 },
      metadata: { clarity_score: 90 }
    });
  });

  it('no toca el body cuando la request no tiene body (GET sin payload)', () => {
    http.get('/api/llm/courses/c1/rubrics').subscribe();
    const req = controller.expectOne('/api/llm/courses/c1/rubrics');
    expect(req.request.body).toBeNull();
    req.flush({ items: [] });
  });
});
