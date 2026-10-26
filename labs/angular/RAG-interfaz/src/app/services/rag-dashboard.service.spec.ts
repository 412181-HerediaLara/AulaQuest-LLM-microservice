import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { ProblemDetail } from '../models/rag-dashboard.models';
import { RagDashboardService } from './rag-dashboard.service';

describe('RagDashboardService', () => {
  let service: RagDashboardService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(RagDashboardService);
    http = TestBed.inject(HttpTestingController);
  });

  it('consumes the backend at /api/llm/rag (HU #4008)', () => {
    service.listDocuments('cohort-1').subscribe();

    const request = http.expectOne(r => r.url === '/api/llm/rag/documents');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('course_cohort_id')).toBe('cohort-1');
    request.flush([]);
  });

  it('describes an RFC 7807 problem detail', () => {
    expect(RagDashboardService.describeError({ detail: 'no autorizado' })).toBe('no autorizado');
    expect(RagDashboardService.describeError({ title: 'Conflict' })).toBe('Conflict');
    expect(RagDashboardService.describeError(undefined)).toBe('Ocurrió un error inesperado');
  });

  it('wraps an error response as a ProblemDetail without breaking the flow', () => {
    let problem: ProblemDetail | undefined;
    service.retryJob('job-1').subscribe({ error: err => (problem = err.problem) });

    const request = http.expectOne('/api/llm/rag/jobs/job-1/retry');
    request.flush(
      { detail: 'Solo se pueden reintentar trabajos en estado FAILED' },
      { status: 409, statusText: 'Conflict' },
    );

    expect(problem?.detail).toBe('Solo se pueden reintentar trabajos en estado FAILED');
  });
});
