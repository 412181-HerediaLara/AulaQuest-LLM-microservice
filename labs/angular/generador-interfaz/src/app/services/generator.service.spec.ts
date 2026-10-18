import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { GeneratorService } from './generator.service';

describe('GeneratorService', () => {
  let service: GeneratorService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [GeneratorService, provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(GeneratorService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('debe crearse correctamente', () => {
    expect(service).toBeTruthy();
  });

  it('ping responde true en 200', () => {
    service.ping().subscribe(res => {
      expect(res).toBe(true);
    });

    const req = httpMock.expectOne('/api/llm/public/ping');
    expect(req.request.method).toBe('GET');
    req.flush('pong');
  });

  it('createGenerationRequest envía POST con Idempotency-Key', () => {
    const cohort = 'cohort-test';
    const payload: any = { kind: 'THEORY', total_questions: 5 };

    service.createGenerationRequest(cohort, payload).subscribe(res => {
      expect(res.id).toBe('req-123');
      expect(res.status).toBe('PENDING');
    });

    const req = httpMock.expectOne(`/demo/generador/api/llm/v1/courses/${cohort}/generation-requests`);
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.has('Idempotency-Key')).toBe(true);
    req.flush({ id: 'req-123', status: 'PENDING', total_questions: 5, attempts: 0 });
  });

  it('maneja errores RFC 7807 mapeando ProblemDetail', () => {
    service.createGenerationRequest('cohort-1', {} as any).subscribe({
      next: () => expect.fail('Debería haber fallado'),
      error: err => {
        expect(err.status).toBe(400);
        expect(err.violations.length).toBe(1);
      },
    });

    const req = httpMock.expectOne('/demo/generador/api/llm/v1/courses/cohort-1/generation-requests');
    req.flush(
      { status: 400, title: 'Bad Request', violations: ['total_questions requerido'] },
      { status: 400, statusText: 'Bad Request' },
    );
  });

  describe('setupFakeGenerator', () => {
    const ADMIN = '/demo/admin/api/llm';

    it('crea credencial y despliegue con el contrato snake_case y asigna el modelo', () => {
      let assigned: string | undefined;
      service.setupFakeGenerator().subscribe(depId => (assigned = depId));

      httpMock.expectOne(`${ADMIN}/admin/provider-credentials`).flush({ items: [] });

      const createCred = httpMock.expectOne(
        req => req.method === 'POST' && req.url === `${ADMIN}/admin/provider-credentials`,
      );
      expect(createCred.request.body).toEqual({ provider_key: 'fake', display_name: 'Fake generador (demo)' });
      createCred.flush({ id: 'cred-1', provider_key: 'fake', display_name: 'Fake generador (demo)', state: 'ACTIVE' });

      httpMock
        .expectOne(`${ADMIN}/admin/evaluator-models`)
        .flush({ items: [{ id: 'dep-x', model_id: 'otro', candidate_slot: 1 }] });

      const createDep = httpMock.expectOne(`${ADMIN}/admin/provider-credentials/cred-1/deployments`);
      expect(createDep.request.body).toEqual({ model_id: 'fake-generator', slot: 2 });
      createDep.flush({ id: 'dep-2', model_id: 'fake-generator', candidate_slot: 2 });

      const assign = httpMock.expectOne(`${ADMIN}/model-assignments/generator`);
      expect(assign.request.method).toBe('PUT');
      expect(assign.request.body).toEqual({ model_deployment_id: 'dep-2' });
      expect(assign.request.headers.has('Idempotency-Key')).toBe(true);
      assign.flush({ model_deployment_id: 'dep-2' });

      expect(assigned).toBe('dep-2');
    });

    it('reutiliza la credencial y el despliegue fake existentes', () => {
      let assigned: string | undefined;
      service.setupFakeGenerator().subscribe(depId => (assigned = depId));

      httpMock.expectOne(`${ADMIN}/admin/provider-credentials`).flush({
        items: [{ id: 'cred-1', provider_key: 'fake', display_name: 'Fake', state: 'ACTIVE' }],
      });
      httpMock
        .expectOne(`${ADMIN}/admin/evaluator-models`)
        .flush({ items: [{ id: 'dep-9', model_id: 'fake-generator', candidate_slot: 3 }] });
      httpMock.expectOne(`${ADMIN}/model-assignments/generator`).flush({ model_deployment_id: 'dep-9' });

      expect(assigned).toBe('dep-9');
    });

    it('sin slot libre devuelve un ProblemDetail 409 y no registra el despliegue', () => {
      let problem: any;
      service.setupFakeGenerator().subscribe({ error: err => (problem = err) });

      httpMock.expectOne(`${ADMIN}/admin/provider-credentials`).flush({
        items: [{ id: 'cred-1', provider_key: 'fake', display_name: 'Fake', state: 'ACTIVE' }],
      });
      httpMock.expectOne(`${ADMIN}/admin/evaluator-models`).flush({
        items: [1, 2, 3].map(slot => ({ id: `dep-${slot}`, model_id: `m-${slot}`, candidate_slot: slot })),
      });
      httpMock.expectNone(`${ADMIN}/admin/provider-credentials/cred-1/deployments`);

      expect(problem.status).toBe(409);
      expect(GeneratorService.formatProblem(problem)).toContain('No hay slot de candidato libre');
    });

    it('normaliza a ProblemDetail un error HTTP del backend', () => {
      let problem: any;
      service.setupFakeGenerator().subscribe({ error: err => (problem = err) });

      httpMock
        .expectOne(`${ADMIN}/admin/provider-credentials`)
        .flush({ status: 503, title: 'Service Unavailable' }, { status: 503, statusText: 'Service Unavailable' });

      expect(problem.status).toBe(503);
      expect(problem.title).toBe('Service Unavailable');
    });
  });

  it('checkModelAssignment lee model_deployment_id', () => {
    let assigned: boolean | undefined;
    service.checkModelAssignment().subscribe(res => (assigned = res));
    httpMock.expectOne('/demo/admin/api/llm/model-assignments/generator').flush({ model_deployment_id: 'dep-1' });
    expect(assigned).toBe(true);
  });

  it('maneja errores 429 con retry_after', () => {
    service.createGenerationRequest('cohort-1', {} as any).subscribe({
      next: () => expect.fail('Debería haber fallado'),
      error: err => {
        expect(err.status).toBe(429);
        expect(err.retry_after).toBe(30);
      },
    });

    const req = httpMock.expectOne('/demo/generador/api/llm/v1/courses/cohort-1/generation-requests');
    req.flush(
      { status: 429, title: 'Quota Exceeded', retry_after: 30, error: 'quota_exceeded' },
      { status: 429, statusText: 'Too Many Requests' },
    );
  });
});
