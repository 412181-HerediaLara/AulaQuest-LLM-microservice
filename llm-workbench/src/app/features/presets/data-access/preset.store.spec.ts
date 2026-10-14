import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  ClonedRubricWire,
  PresetDetailWire,
  PresetPageWire,
  PublishPresetRequest
} from '../models/preset.models';
import { PresetApiService } from './preset-api.service';
import { PresetStore } from './preset.store';

describe('PresetStore', () => {
  let store: PresetStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockWireSummaryPublic = {
    id: 'pre-pub',
    title: 'Preset Público',
    author_name: 'Profesor X',
    visibility: 'PUBLIC' as const,
    dimension_count: 2,
    golden_set_case_count: 5,
    created_at: '2026-01-01T00:00:00Z'
  };

  const mockWireSummaryCourse = {
    id: 'pre-crs',
    title: 'Preset Curso',
    author_name: 'Profesor Y',
    visibility: 'COURSE' as const,
    dimension_count: 1,
    golden_set_case_count: 0,
    created_at: '2026-01-02T00:00:00Z'
  };

  const mockPageWire: PresetPageWire = {
    items: [mockWireSummaryPublic, mockWireSummaryCourse],
    total: 2,
    page: 0,
    size: 20
  };

  const mockDetailWire: PresetDetailWire = {
    id: 'pre-pub',
    title: 'Preset Público',
    description: 'Descripción test',
    author_user_id: 'usr-1',
    author_name: 'Profesor X',
    visibility: 'PUBLIC',
    course_id: 'curso-test-202',
    suggested_user_prompt: 'Prompt',
    rubric_snapshot: {
      name: 'Rúbrica Snapshot',
      dimensions: []
    },
    golden_set_snapshot: null,
    created_at: '2026-01-01T00:00:00Z'
  };

  const mockClonedWire: ClonedRubricWire = {
    id: 'rub-cloned',
    family_id: 'fam-cloned',
    version: 1,
    name: 'Rúbrica Clonada',
    state: 'DRAFT',
    revision: 1,
    rubric_kind: 'COURSE_CUSTOM',
    user_prompt: 'Prompt',
    custom_dimensions: []
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        PresetApiService,
        PresetStore
      ]
    });

    store = TestBed.inject(PresetStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('curso-test-202');
  });

  afterEach(() => {
    controller.verify();
  });

  it('inicia con estado vacío y filtros por defecto', () => {
    expect(store.presets()).toEqual([]);
    expect(store.selectedPreset()).toBeNull();
    expect(store.total()).toBe(0);
    expect(store.loading()).toBe(false);
    expect(store.cloning()).toBe(false);
    expect(store.publishing()).toBe(false);
    expect(store.error()).toBeNull();
    expect(store.searchQuery()).toBe('');
    expect(store.visibilityFilter()).toBe('ALL');
  });

  it('loadPresets carga los presets y actualiza filteredPresets, publicPresets y coursePresets', async () => {
    const promise = store.loadPresets();
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets') &&
      r.params.get('course_id') === 'curso-test-202'
    );
    req.flush(mockPageWire);

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.presets().length).toBe(2);
    expect(store.publicPresets().length).toBe(1);
    expect(store.coursePresets().length).toBe(1);

    store.setVisibilityFilter('PUBLIC');
    expect(store.filteredPresets().length).toBe(1);
    expect(store.filteredPresets()[0].id).toBe('pre-pub');

    store.setVisibilityFilter('COURSE');
    expect(store.filteredPresets().length).toBe(1);
    expect(store.filteredPresets()[0].id).toBe('pre-crs');
  });

  it('selectPreset carga el detalle de una plantilla y actualiza canClone', async () => {
    expect(store.canClone()).toBe(false);

    const promise = store.selectPreset('pre-pub');
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets/pre-pub') &&
      r.params.get('course_id') === 'curso-test-202'
    );
    req.flush(mockDetailWire);

    const detail = await promise;

    expect(store.loading()).toBe(false);
    expect(detail).toBeDefined();
    expect(store.selectedPreset()?.id).toBe('pre-pub');
    expect(store.canClone()).toBe(true);
  });

  it('cloneToActiveCourse clona el preset y actualiza el mensaje de feedback', async () => {
    // Primero seleccionamos
    const selPromise = store.selectPreset('pre-pub');
    controller.expectOne((r) => r.url.endsWith('/evaluation-presets/pre-pub')).flush(mockDetailWire);
    await selPromise;

    const clonePromise = store.cloneToActiveCourse();
    expect(store.cloning()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluation-presets/pre-pub/clone-to-course/curso-test-202')
    );
    req.flush(mockClonedWire);

    const cloned = await clonePromise;

    expect(store.cloning()).toBe(false);
    expect(cloned?.name).toBe('Rúbrica Clonada');
    expect(store.feedbackMessage()).toContain('¡Preset clonado exitosamente');
  });

  it('publishPreset publica y recarga la lista', async () => {
    const request: PublishPresetRequest = {
      title: 'Nueva plantilla',
      description: 'Desc',
      authorName: 'Profesor X',
      visibility: 'PUBLIC',
      sourceRubricVersionId: 'rub-1'
    };

    const pubPromise = store.publishPreset(request);
    expect(store.publishing()).toBe(true);

    const postReq = controller.expectOne((r) => r.url.endsWith('/evaluation-presets') && r.method === 'POST');
    postReq.flush(mockDetailWire);

    // Permitir microtask antes de expectOne de loadPresets
    await Promise.resolve();

    const listReq = controller.expectOne((r) => r.url.endsWith('/evaluation-presets') && r.method === 'GET');
    listReq.flush(mockPageWire);

    const created = await pubPromise;

    expect(store.publishing()).toBe(false);
    expect(created?.title).toBe('Preset Público');
    expect(store.feedbackMessage()).toContain('publicada con éxito');
  });

  it('clearFeedback limpia mensajes de feedback y de error', () => {
    store.clearFeedback();
    expect(store.feedbackMessage()).toBeNull();
    expect(store.error()).toBeNull();
  });

  it('setSearchQuery propaga el texto y lo envía como parámetro q', async () => {
    store.setSearchQuery('algebra');

    const promise = store.loadPresets();
    const req = controller.expectOne((r) => r.url.endsWith('/evaluation-presets'));
    expect(req.request.params.get('q')).toBe('algebra');
    req.flush(mockPageWire);
    await promise;

    expect(store.searchQuery()).toBe('algebra');
  });

  it('loadPresets registra un mensaje humano cuando la API responde con error HTTP', async () => {
    const promise = store.loadPresets();

    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets'))
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.error()).toBeTruthy();
  });

  it('loadPresets usa el mensaje de respaldo ante un error no HTTP', async () => {
    const api = TestBed.inject(PresetApiService);
    vi.spyOn(api, 'listPresets').mockReturnValue(throwError(() => new Error('red caída')));

    await store.loadPresets();

    expect(store.error()).toBe('Error al cargar presets comunitarios');
  });

  it('selectPreset devuelve null y registra el error cuando falla', async () => {
    const promise = store.selectPreset('pre-inexistente');

    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets/pre-inexistente'))
      .flush({ detail: 'not found' }, { status: 404, statusText: 'Not Found' });

    const detail = await promise;

    expect(detail).toBeNull();
    expect(store.selectedPreset()).toBeNull();
    expect(store.error()).toBeTruthy();
  });

  it('cloneToActiveCourse exige preset y curso activos', async () => {
    context.setCourseId('');

    const result = await store.cloneToActiveCourse();

    expect(result).toBeNull();
    expect(store.error()).toBe('Debe seleccionar un preset y tener un curso activo en el contexto');
  });

  it('cloneToActiveCourse registra el error cuando falla la clonación', async () => {
    const promise = store.cloneToActiveCourse('pre-pub');

    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets/pre-pub/clone-to-course/curso-test-202'))
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    const result = await promise;

    expect(result).toBeNull();
    expect(store.cloning()).toBe(false);
    expect(store.error()).toBeTruthy();
  });

  it('publishPreset registra el error cuando falla la publicación', async () => {
    const request: PublishPresetRequest = {
      title: 'Plantilla rota',
      description: 'Desc',
      authorName: 'Profesor X',
      visibility: 'PUBLIC',
      sourceRubricVersionId: 'rub-1'
    };

    const promise = store.publishPreset(request);

    controller
      .expectOne((r) => r.url.endsWith('/evaluation-presets') && r.method === 'POST')
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    const result = await promise;

    expect(result).toBeNull();
    expect(store.publishing()).toBe(false);
    expect(store.error()).toBeTruthy();
  });
});
