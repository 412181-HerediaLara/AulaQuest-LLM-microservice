import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type {
  CourseGoldenSetView,
  CreateGoldenSetDraftRequest,
  CreateImportBatchRequest,
  EligibleInteraction,
  GoldenSetCaseInput,
  GoldenSetCaseSummary,
  GoldenSetDetail,
  SyntheticCaseRequest,
  SyntheticProposalResponse
} from '../models/golden-set.models';
import { GoldenSetApiService } from './golden-set-api.service';

describe('GoldenSetApiService', () => {
  let service: GoldenSetApiService;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    service = TestBed.inject(GoldenSetApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('listGoldenSets realiza GET y desenvuelve items de la página', () => {
    const mockSets: CourseGoldenSetView[] = [
      {
        id: 'gs-1',
        familyId: 'fam-1',
        name: 'Set 1',
        version: 1,
        state: 'PUBLISHED',
        cases: []
      }
    ];

    let result: readonly CourseGoldenSetView[] | undefined;
    service.listGoldenSets('course-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/golden-sets'));
    expect(req.request.method).toBe('GET');
    req.flush({ items: mockSets });

    expect(result).toEqual(mockSets);
  });

  it('getGoldenSetDetail realiza GET con el path del recurso', () => {
    const mockDetail: GoldenSetDetail = {
      id: 'gs-1',
      familyId: 'fam-1',
      name: 'Set 1',
      version: 1,
      state: 'DRAFT',
      cases: []
    };

    let result: GoldenSetDetail | undefined;
    service.getGoldenSetDetail('course-1', 'gs-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/golden-sets/gs-1'));
    expect(req.request.method).toBe('GET');
    req.flush(mockDetail);

    expect(result).toEqual(mockDetail);
  });

  it('getGoldenSetDetailsBatch realiza un POST con las versiones y desenvuelve items', () => {
    const details: GoldenSetDetail[] = [
      { id: 'gs-1', familyId: 'fam-1', name: 'Set 1', version: 1, state: 'PUBLISHED', cases: [] },
      { id: 'gs-2', familyId: 'fam-2', name: 'Set 2', version: 2, state: 'PUBLISHED', cases: [] }
    ];
    let result: readonly GoldenSetDetail[] | undefined;
    service.getGoldenSetDetailsBatch('course-1', ['gs-1', 'gs-2']).subscribe((value) => {
      result = value;
    });
    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/details:batch')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ version_ids: ['gs-1', 'gs-2'] });
    req.flush({ items: details });
    expect(result).toEqual(details);
  });

  it('createDraft realiza POST con el cuerpo de CreateGoldenSetDraftRequest', () => {
    const request: CreateGoldenSetDraftRequest = {
      name: 'Nuevo borrador'
    };

    service.createDraft('course-1', request).subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/golden-sets'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(request);
    req.flush({});
  });

  it('copyFromBase realiza POST a /copy-from-base/{baseVersionId}', () => {
    service.copyFromBase('course-1', 'base-v1').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/copy-from-base/base-v1')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush({});
  });

  it('addCase mapea referenceFeedback a scoreJustifications si está presente', () => {
    const input: GoldenSetCaseInput = {
      transcript: [{ role: 'STUDENT', content: 'Pregunta' }],
      author: 'docente-1',
      referenceScores: { dim1: 90 },
      referenceFeedback: { dim1: 'Buen trabajo' }
    };

    let result: GoldenSetCaseSummary | undefined;
    service.addCase('course-1', 'gs-1', input).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/gs-1/cases')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      transcript: [{ role: 'STUDENT', content: 'Pregunta' }],
      author: 'docente-1',
      referenceScores: { dim1: 90 },
      scoreJustifications: { dim1: 'Buen trabajo' }
    });
    req.flush({ id: 'case-1', order: 1, author: 'docente-1', reviewState: 'ACCEPTED' });

    expect(result).toEqual({ id: 'case-1', order: 1, author: 'docente-1', reviewState: 'ACCEPTED' });
  });

  it('updateCase realiza PATCH con toCaseRequest', () => {
    const input: GoldenSetCaseInput = {
      transcript: [{ role: 'STUDENT', content: 'Pregunta mod' }],
      author: 'docente-1',
      referenceScores: { dim1: 85 }
    };

    service.updateCase('course-1', 'gs-1', 'case-1', input).subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/gs-1/cases/case-1')
    );
    expect(req.request.method).toBe('PATCH');
    expect(req.request.body).toEqual({
      transcript: [{ role: 'STUDENT', content: 'Pregunta mod' }],
      author: 'docente-1',
      referenceScores: { dim1: 85 }
    });
    req.flush({});
  });

  it('publish realiza POST al endpoint publish', () => {
    service.publish('course-1', 'gs-1').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/gs-1/publish')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush({});
  });

  it('createNextVersion realiza POST al endpoint next-version', () => {
    service.createNextVersion('course-1', 'gs-1').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/gs-1/next-version')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush({});
  });

  it('deleteDraft realiza DELETE al endpoint de la versión', () => {
    service.deleteDraft('course-1', 'gs-1').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-sets/gs-1')
    );
    expect(req.request.method).toBe('DELETE');
    req.flush(null);
  });

  it('getEligibleInteractions realiza GET y mapea items o array vacío si items es null/undefined', () => {
    const mockInteractions: EligibleInteraction[] = [
      {
        interactionId: 'ei-1',
        interactionSummary: 'Resumen',
        challengeId: 'ch-1',
        challengeName: 'Desafío 1'
      }
    ];

    let result: readonly EligibleInteraction[] | undefined;
    service.getEligibleInteractions('course-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/eligible-interactions')
    );
    expect(req.request.method).toBe('GET');
    req.flush({ items: mockInteractions });

    expect(result).toEqual(mockInteractions);

    let empty: readonly EligibleInteraction[] | undefined;
    service.getEligibleInteractions('course-1').subscribe((res) => {
      empty = res;
    });
    controller.expectOne((r) => r.url.endsWith('/courses/course-1/eligible-interactions')).flush({});
    expect(empty).toEqual([]);
  });

  it('generateSyntheticCase realiza POST a /synthetic-golden-set-cases', () => {
    const payload: SyntheticCaseRequest = { count: 3 };
    const mockResponse: SyntheticProposalResponse = {
      id: 'prop-1',
      state: 'PENDING',
      items: []
    };

    let result: SyntheticProposalResponse | undefined;
    service.generateSyntheticCase('course-1', payload).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/synthetic-golden-set-cases')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockResponse);

    expect(result).toEqual(mockResponse);
  });

  it('createImportBatch envía encabezado Idempotency-Key', () => {
    const payload: CreateImportBatchRequest = {
      goldenSetVersionId: 'v-1',
      format: 'JSON',
      rows: [{ a: 1 }]
    };

    service.createImportBatch('course-1', payload, 'idem-key-123').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-set-imports')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-key-123');
    expect(req.request.body).toEqual(payload);
    req.flush({ id: 'batch-1' });
  });

  it('validateImportBatch y commitImportBatch envían POST', () => {
    service.validateImportBatch('course-1', 'batch-1').subscribe();
    const req1 = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-set-imports/batch-1/validate')
    );
    expect(req1.request.method).toBe('POST');
    req1.flush({ id: 'batch-1', status: 'VALIDATED' });

    service.commitImportBatch('course-1', 'batch-1').subscribe();
    const req2 = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/golden-set-imports/batch-1/commit')
    );
    expect(req2.request.method).toBe('POST');
    req2.flush(null);
  });
});
