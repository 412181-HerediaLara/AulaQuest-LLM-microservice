import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { CalibrationDraftApiService } from './calibration-draft-api.service';

describe('CalibrationDraftApiService', () => {
  let service: CalibrationDraftApiService;
  let controller: HttpTestingController;
  const selection = { rubricVersionId: 'rub-1', goldenSetVersionId: 'gs-1', challengeId: 'ch-1', skillVersionIds: [] };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(CalibrationDraftApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  it('crea el borrador del desafío con baseline como texto y una Idempotency-Key', () => {
    service.createDraft('c-1', 'ch-1', '{"a":1}', selection).subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/courses/c-1/calibration-drafts'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ challengeId: 'ch-1', baseline: '{"a":1}', selection });
    expect(typeof req.request.body.baseline).toBe('string');
    expect(req.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    req.flush({});
  });

  it('actualiza con la revisión vigente y una clave nueva en cada envío', () => {
    service.updateDraft('c-1', 'd-1', 3, '{}', selection).subscribe();
    service.updateDraft('c-1', 'd-1', 4, '{}', selection).subscribe();

    const [first, second] = controller.match((r) => r.url.endsWith('/calibration-drafts/d-1'));
    expect(first?.request.method).toBe('PATCH');
    expect(first?.request.body.revision).toBe(3);
    expect(second?.request.body.revision).toBe(4);
    expect(first?.request.headers.get('Idempotency-Key')).not.toBe(second?.request.headers.get('Idempotency-Key'));
    first?.flush({});
    second?.flush({});
  });

  it('lee el borrador y sus recursos', () => {
    service.getDraft('c-1', 'd-1').subscribe();
    service.getResources('c-1', 'd-1').subscribe();

    controller.expectOne((r) => r.url.endsWith('/calibration-drafts/d-1') && r.method === 'GET').flush({});
    controller.expectOne((r) => r.url.endsWith('/calibration-drafts/d-1/resources')).flush({});
  });
});
