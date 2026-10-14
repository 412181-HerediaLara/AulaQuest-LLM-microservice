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
});
