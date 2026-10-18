import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type {
  ClonedRubricResult,
  ClonedRubricWire,
  PresetDetail,
  PresetDetailWire,
  PresetPage,
  PresetPageWire,
  PublishPresetRequest
} from '../models/preset.models';
import { wireCaseInterceptor } from '../../../core/http/wire-case.interceptor';
import { PresetApiService } from './preset-api.service';

describe('PresetApiService', () => {
  let service: PresetApiService;
  let controller: HttpTestingController;

  const mockWireSummary = {
    id: 'pre-1',
    title: 'Preset Prueba',
    author_name: 'Profesor X',
    visibility: 'PUBLIC' as const,
    dimension_count: 2,
    golden_set_case_count: 5,
    created_at: '2026-01-01T00:00:00Z'
  };

  const mockWireDetail: PresetDetailWire = {
    id: 'pre-1',
    title: 'Preset Prueba',
    description: 'Descripción test',
    author_user_id: 'usr-1',
    author_name: 'Profesor X',
    visibility: 'PUBLIC',
    course_id: 'curso-1',
    suggested_user_prompt: 'Prompt sugerido',
    rubric_snapshot: {
      name: 'Rúbrica Snapshot',
      dimensions: [
        {
          key: 'dim1',
          label: 'Dimensión 1',
          criterion: 'Criterio 1',
          weight: 50,
          anchors: {
            low: { behavior: 'Bajo', reference_score: 20 },
            medium: { behavior: 'Medio', reference_score: 50 },
            high: { behavior: 'Alto', reference_score: 100 }
          }
        }
      ]
    },
    golden_set_snapshot: null,
    created_at: '2026-01-01T00:00:00Z'
  };

  const mockClonedWire: ClonedRubricWire = {
    id: 'rub-cloned-1',
    family_id: 'fam-1',
    version: 1,
    name: 'Rúbrica Clonada',
    state: 'DRAFT',
    revision: 1,
    rubric_kind: 'COURSE_CUSTOM',
    user_prompt: 'Prompt',
    custom_dimensions: [
      {
        key: 'dim1',
        label: 'Dimensión 1',
        criterion: 'Criterio 1',
        weight: 100,
        anchors: {
          low: { behavior: 'Bajo', reference_score: 0 },
          medium: { behavior: 'Medio', reference_score: 50 },
          high: { behavior: 'Alto', reference_score: 100 }
        }
      }
    ]
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([wireCaseInterceptor])), provideHttpClientTesting()]
    });
    service = TestBed.inject(PresetApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('listPresets formatea query params y mapea items desde snake_case', () => {
    const mockPageWire: PresetPageWire = {
      items: [mockWireSummary],
      total: 1,
      page: 0,
      size: 10
    };

    let result: PresetPage | undefined;
    service.listPresets({ q: 'test', courseId: 'curso-1', page: 0, size: 10 }).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets') &&
      r.params.get('q') === 'test' &&
      r.params.get('course_id') === 'curso-1' &&
      r.params.get('page') === '0' &&
      r.params.get('size') === '10'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockPageWire);

    expect(result).toEqual({
      items: [
        {
          id: 'pre-1',
          title: 'Preset Prueba',
          authorName: 'Profesor X',
          visibility: 'PUBLIC',
          dimensionCount: 2,
          goldenSetCaseCount: 5,
          createdAt: '2026-01-01T00:00:00Z'
        }
      ],
      total: 1,
      page: 0,
      size: 10
    });
  });

  it('getPreset obtiene el detalle y mapea snapshots y anchors', () => {
    let result: PresetDetail | undefined;
    service.getPreset('pre-1', 'curso-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets/pre-1') &&
      r.params.get('course_id') === 'curso-1'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockWireDetail);

    expect(result).toBeDefined();
    expect(result?.title).toBe('Preset Prueba');
    expect(result?.rubricSnapshot.dimensions?.[0].anchors.low.referenceScore).toBe(20);
  });

  it('publishPreset envía Idempotency-Key y mapea el payload a snake_case', () => {
    const request: PublishPresetRequest = {
      title: 'Nuevo Preset',
      description: 'Desc',
      authorName: 'Docente Y',
      visibility: 'PUBLIC',
      courseId: 'curso-1',
      sourceRubricVersionId: 'rub-v1',
      sourceGoldenSetVersionId: 'gs-v1'
    };

    service.publishPreset(request, 'my-idempotency-key').subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/evaluation-presets'));
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('my-idempotency-key');
    expect(req.request.body).toEqual({
      title: 'Nuevo Preset',
      description: 'Desc',
      author_name: 'Docente Y',
      visibility: 'PUBLIC',
      course_id: 'curso-1',
      source_rubric_version_id: 'rub-v1',
      source_golden_set_version_id: 'gs-v1'
    });
    req.flush(mockWireDetail);
  });

  it('clonePresetToCourse envía Idempotency-Key y mapea la respuesta a ClonedRubricResult', () => {
    let result: ClonedRubricResult | undefined;
    service.clonePresetToCourse('pre-1', 'curso-1', 'idem-clone-key').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets/pre-1/clone-to-course/curso-1')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-clone-key');
    req.flush(mockClonedWire);

    expect(result).toBeDefined();
    expect(result?.familyId).toBe('fam-1');
    expect(result?.customDimensions[0].anchors.medium.referenceScore).toBe(50);
  });

  it('listPresets omite los filtros vacíos y solo envía los provistos', () => {
    service.listPresets().subscribe();
    const noParams = controller.expectOne((r) => r.url.endsWith('/evaluation-presets'));
    expect(noParams.request.params.keys()).toEqual([]);
    noParams.flush({ items: [], total: 0, page: 0, size: 20 });

    service.listPresets({ q: '   ', courseId: '  ', page: 3 }).subscribe();
    const partial = controller.expectOne((r) => r.url.endsWith('/evaluation-presets'));
    expect(partial.request.params.has('q')).toBe(false);
    expect(partial.request.params.has('course_id')).toBe(false);
    expect(partial.request.params.get('page')).toBe('3');
    expect(partial.request.params.has('size')).toBe(false);
    partial.flush({ items: [], total: 0, page: 3, size: 20 });
  });

  it('getPreset sin courseId no agrega el parámetro course_id', () => {
    service.getPreset('pre-1').subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-1'));
    expect(req.request.params.has('course_id')).toBe(false);
    req.flush(mockWireDetail);
  });

  it('publishPreset usa null cuando no hay curso ni golden set de origen', () => {
    const request: PublishPresetRequest = {
      title: 'Sin curso',
      description: 'Desc',
      authorName: 'Docente',
      visibility: 'PRIVATE',
      sourceRubricVersionId: 'rub-v1'
    };

    service.publishPreset(request, 'key').subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/evaluation-presets'));
    expect(req.request.body).toEqual({
      title: 'Sin curso',
      description: 'Desc',
      author_name: 'Docente',
      visibility: 'PRIVATE',
      course_id: null,
      source_rubric_version_id: 'rub-v1',
      source_golden_set_version_id: null
    });
    req.flush(mockWireDetail);
  });

  it('mapea nombres camelCase y completa el nombre del snapshot desde el título', () => {
    const camelItem = {
      id: 'pre-2',
      title: 'Camel',
      authorName: 'Autora',
      visibility: 'PRIVATE' as const,
      dimensionCount: 3,
      goldenSetCaseCount: 4,
      createdAt: '2026-02-02T00:00:00Z'
    };

    let page: PresetPage | undefined;
    service.listPresets().subscribe((res) => (page = res));
    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets'))
      .flush({ items: [camelItem], total: 1, page: 0, size: 20 });
    expect(page?.items[0]).toEqual({
      id: 'pre-2',
      title: 'Camel',
      authorName: 'Autora',
      visibility: 'PRIVATE',
      dimensionCount: 3,
      goldenSetCaseCount: 4,
      createdAt: '2026-02-02T00:00:00Z'
    });

    let detail: PresetDetail | undefined;
    service.getPreset('pre-1').subscribe((res) => (detail = res));
    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets/pre-1'))
      .flush({ ...mockWireDetail, title: 'Sin nombre', rubric_snapshot: {} });
    expect(detail?.rubricSnapshot.name).toBe('Sin nombre');
    expect(detail?.rubricSnapshot.dimensions).toEqual([]);
  });
});

/**
 * Cuando el tráfico NO pasa por `wireCaseInterceptor` (p. ej. respuestas ya
 * snake_case de un adaptador), los mappers deben seguir resolviendo los campos
 * con sus fallbacks snake_case.
 */
describe('PresetApiService (wire snake_case sin interceptor)', () => {
  let service: PresetApiService;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()]
    });
    service = TestBed.inject(PresetApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  it('listPresets mapea resúmenes snake_case', () => {
    let result: PresetPage | undefined;
    service.listPresets().subscribe((res) => (result = res));

    controller.expectOne((r) => r.url.endsWith('/evaluation-presets')).flush({
      items: [
        {
          id: 'pre-1',
          title: 'Snake',
          author_name: 'Autora',
          visibility: 'PUBLIC',
          dimension_count: 4,
          golden_set_case_count: 6,
          created_at: '2026-03-03T00:00:00Z'
        }
      ],
      total: 1,
      page: 0,
      size: 20
    });

    expect(result?.items[0]).toEqual({
      id: 'pre-1',
      title: 'Snake',
      authorName: 'Autora',
      visibility: 'PUBLIC',
      dimensionCount: 4,
      goldenSetCaseCount: 6,
      createdAt: '2026-03-03T00:00:00Z'
    });
  });

  it('getPreset mapea detalle y dimensiones snake_case, con nombre desde el título', () => {
    let result: PresetDetail | undefined;
    service.getPreset('pre-1').subscribe((res) => (result = res));

    controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-1')).flush({
      id: 'pre-1',
      title: 'Detalle snake',
      description: 'Desc',
      author_user_id: 'usr-1',
      author_name: 'Autor',
      visibility: 'PRIVATE',
      course_id: null,
      suggested_user_prompt: null,
      rubric_snapshot: {
        custom_dimensions: [
          {
            key: 'dim1',
            label: 'Dimensión',
            criterion: 'Criterio',
            weight: 100,
            anchors: {
              low: { behavior: 'Bajo', reference_score: 10 },
              medium: { behavior: 'Medio', reference_score: 50 },
              high: { behavior: 'Alto', reference_score: 90 }
            }
          }
        ]
      },
      golden_set_snapshot: null,
      created_at: '2026-03-03T00:00:00Z'
    });

    expect(result?.rubricSnapshot.name).toBe('Detalle snake');
    expect(result?.rubricSnapshot.dimensions?.[0].anchors.low.referenceScore).toBe(10);
    expect(result?.goldenSetSnapshot).toBeNull();
  });

  it('publishPreset y clonePresetToCourse mapean respuestas snake_case', () => {
    let published: PresetDetail | undefined;
    service
      .publishPreset({
        title: 'T',
        description: 'D',
        authorName: 'A',
        visibility: 'PUBLIC',
        sourceRubricVersionId: 'rub-1'
      })
      .subscribe((res) => (published = res));

    controller.expectOne((r) => r.url.endsWith('/evaluation-presets')).flush({
      id: 'pre-9',
      title: 'Publicado',
      description: 'D',
      author_user_id: 'usr-9',
      author_name: 'Autor 9',
      visibility: 'PUBLIC',
      course_id: 'course-9',
      suggested_user_prompt: 'P',
      rubric_snapshot: { name: 'Snapshot', dimensions: [] },
      golden_set_snapshot: null,
      created_at: '2026-03-03T00:00:00Z'
    });
    expect(published?.authorName).toBe('Autor 9');

    let cloned: ClonedRubricResult | undefined;
    service.clonePresetToCourse('pre-9', 'course-9').subscribe((res) => (cloned = res));

    controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-9/clone-to-course/course-9')).flush({
      id: 'rub-9',
      family_id: 'fam-9',
      version: 2,
      name: 'Clonada',
      state: 'DRAFT',
      revision: 1,
      rubric_kind: 'COURSE_CUSTOM',
      user_prompt: 'P',
      custom_dimensions: [
        {
          key: 'd',
          label: 'D',
          criterion: 'C',
          weight: 100,
          anchors: {
            low: { behavior: 'B', reference_score: 1 },
            medium: { behavior: 'M', reference_score: 2 },
            high: { behavior: 'H', reference_score: 3 }
          }
        }
      ]
    });
    expect(cloned?.familyId).toBe('fam-9');
    expect(cloned?.rubricKind).toBe('COURSE_CUSTOM');
    expect(cloned?.customDimensions[0].anchors.high.referenceScore).toBe(3);
  });

  it('aplica los valores por defecto cuando faltan campos del wire', () => {
    let page: PresetPage | undefined;
    service.listPresets().subscribe((res) => (page = res));
    controller.expectOne((r) => r.url.endsWith('/evaluation-presets')).flush({});
    expect(page).toEqual({ items: [], total: 0, page: 0, size: 20 });

    let detail: PresetDetail | undefined;
    service.getPreset('pre-sin-datos').subscribe((res) => (detail = res));
    controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-sin-datos')).flush({});
    expect(detail?.rubricSnapshot.dimensions).toEqual([]);

    let cloned: ClonedRubricResult | undefined;
    service.clonePresetToCourse('pre-sin-datos', 'course-1').subscribe((res) => (cloned = res));
    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets/pre-sin-datos/clone-to-course/course-1'))
      .flush({});
    expect(cloned?.customDimensions).toEqual([]);
  });

  it('usa 0 como referencia cuando las anclas no declaran puntaje', () => {
    let detail: PresetDetail | undefined;
    service.getPreset('pre-1').subscribe((res) => (detail = res));

    controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-1')).flush({
      id: 'pre-1',
      title: 'Sin scores',
      description: 'D',
      author_user_id: 'u',
      author_name: 'A',
      visibility: 'PUBLIC',
      course_id: null,
      suggested_user_prompt: null,
      rubric_snapshot: {
        name: 'R',
        dimensions: [
          {
            key: 'd',
            label: 'D',
            criterion: 'C',
            weight: 100,
            anchors: {
              low: { behavior: 'Bajo' },
              medium: { behavior: 'Medio' },
              high: { behavior: 'Alto' }
            }
          }
        ]
      },
      golden_set_snapshot: null,
      created_at: '2026-03-03T00:00:00Z'
    });

    const anchors = detail?.rubricSnapshot.dimensions?.[0].anchors;
    expect(anchors?.low.referenceScore).toBe(0);
    expect(anchors?.medium.referenceScore).toBe(0);
    expect(anchors?.high.referenceScore).toBe(0);
  });
});
