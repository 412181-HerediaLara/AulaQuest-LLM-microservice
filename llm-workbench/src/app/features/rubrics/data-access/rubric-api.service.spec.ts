import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type { RubricTemplateSummary } from '../models/rubric.models';
import { RubricApiService } from './rubric-api.service';

describe('RubricApiService', () => {
  let service: RubricApiService;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    service = TestBed.inject(RubricApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('createDraft envía templateVersionId (requerido por CreateFromTemplateRequest)', () => {
    service.createDraft('course-1', { templateVersionId: 'tpl-1', name: 'Mi rúbrica' }).subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/rubrics'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ templateVersionId: 'tpl-1', name: 'Mi rúbrica' });
    req.flush({});
  });

  it('updateDimensions envía el header If-Match con la revisión y el nombre en el body', () => {
    service
      .updateDimensions('course-1', 'version-1', 7, { name: 'Mi rúbrica', dimensions: [] })
      .subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/rubrics/version-1')
    );
    expect(req.request.method).toBe('PATCH');
    expect(req.request.headers.get('If-Match')).toBe('7');
    expect(req.request.body).toEqual({ name: 'Mi rúbrica', dimensions: [] });
    req.flush({});
  });

  it('listTemplates acepta arreglo plano, página con items o respuesta vacía', () => {
    let plain: readonly RubricTemplateSummary[] | undefined;
    service.listTemplates().subscribe((res) => (plain = res));
    controller.expectOne((r) => r.url.endsWith('/rubric-templates')).flush([{ id: 'tpl-a', name: 'A' }]);
    expect(plain).toEqual([{ id: 'tpl-a', name: 'A' }]);

    let paged: readonly RubricTemplateSummary[] | undefined;
    service.listTemplates().subscribe((res) => (paged = res));
    controller.expectOne((r) => r.url.endsWith('/rubric-templates')).flush({ items: [{ id: 'tpl-b', name: 'B' }] });
    expect(paged).toEqual([{ id: 'tpl-b', name: 'B' }]);

    let empty: readonly RubricTemplateSummary[] | undefined;
    service.listTemplates().subscribe((res) => (empty = res));
    controller.expectOne((r) => r.url.endsWith('/rubric-templates')).flush({});
    expect(empty).toEqual([]);
  });
});
