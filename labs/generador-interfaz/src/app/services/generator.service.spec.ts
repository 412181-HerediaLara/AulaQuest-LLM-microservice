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

  it('maneja errores 429 con retry_after', () => {
    service.createGenerationRequest('cohort-1', {} as any).subscribe({
      next: () => expect.fail('Debería haber fallado'),
      error: err => {
        expect(err.status).toBe(429);
        expect(err.retry_after).toBe(30);
        expect(err.retryAfter).toBe(30);
      },
    });

    const req = httpMock.expectOne('/demo/generador/api/llm/v1/courses/cohort-1/generation-requests');
    req.flush(
      { status: 429, title: 'Quota Exceeded', retry_after: 30, error: 'quota_exceeded' },
      { status: 429, statusText: 'Too Many Requests' },
    );
  });
});
