import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  CreateRubricDraftRequest,
  RubricDimension,
  RubricSummary,
  RubricTemplateSummary,
  RubricVersion
} from '../models/rubric.models';
import { RubricApiService } from './rubric-api.service';
import { RubricStore } from './rubric.store';

describe('RubricStore', () => {
  let store: RubricStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockDraftSummary: RubricSummary = {
    id: 'rub-1',
    familyId: 'fam-1',
    version: 1,
    revision: 1,
    name: 'Rúbrica Borrador',
    state: 'DRAFT'
  };

  const mockPublishedSummary: RubricSummary = {
    ...mockDraftSummary,
    id: 'rub-pub',
    state: 'PUBLISHED'
  };

  const mockDimensions: readonly RubricDimension[] = [
    {
      key: 'dim1',
      label: 'Dimensión 1',
      criterion: 'Criterio 1',
      weight: 50,
      anchors: {
        low: { behavior: 'Bajo', referenceScore: 20, example: 'ej1' },
        medium: { behavior: 'Medio', referenceScore: 60, example: 'ej2' },
        high: { behavior: 'Alto', referenceScore: 100, example: 'ej3' }
      }
    },
    {
      key: 'dim2',
      label: 'Dimensión 2',
      criterion: 'Criterio 2',
      weight: 50,
      anchors: {
        low: { behavior: 'Bajo', referenceScore: 20, example: 'ej1' },
        medium: { behavior: 'Medio', referenceScore: 60, example: 'ej2' },
        high: { behavior: 'Alto', referenceScore: 100, example: 'ej3' }
      }
    }
  ];

  const mockDetail: RubricVersion = {
    id: 'rub-1',
    familyId: 'fam-1',
    version: 1,
    revision: 1,
    name: 'Rúbrica Borrador',
    state: 'DRAFT',
    dimensions: mockDimensions
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        RubricApiService,
        RubricStore
      ]
    });

    store = TestBed.inject(RubricStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('curso-rubric-999');
  });

  afterEach(() => {
    controller.verify();
  });

  it('inicia con estado por defecto', () => {
    expect(store.rubrics()).toEqual([]);
    expect(store.templates()).toEqual([]);
    expect(store.selectedRubric()).toBeNull();
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
    expect(store.totalWeight()).toBe(0);
    expect(store.isWeightValid()).toBe(false);
  });

  it('loadRubrics carga rúbricas y filtra borradores y publicadas', async () => {
    const promise = store.loadRubrics();
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics')
    );
    expect(req.request.method).toBe('GET');
    req.flush({ items: [mockDraftSummary, mockPublishedSummary] });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.rubrics().length).toBe(2);
    expect(store.draftRubrics()).toEqual([mockDraftSummary]);
    expect(store.publishedRubrics()).toEqual([mockPublishedSummary]);
  });

  it('loadTemplates carga plantillas del catálogo', async () => {
    const templates: RubricTemplateSummary[] = [
      {
        id: 'tpl-1',
        name: 'Plantilla General',
        description: 'Desc'
      }
    ];

    const promise = store.loadTemplates();
    const req = controller.expectOne((r) => r.url.endsWith('/rubric-templates'));
    req.flush(templates);

    await promise;
    expect(store.templates()).toEqual(templates);
  });

  it('selectRubric carga detalle y calcula totalWeight e isWeightValid', async () => {
    const promise = store.selectRubric('rub-1');
    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')
    );
    req.flush(mockDetail);

    await promise;
    expect(store.selectedRubric()).toEqual(mockDetail);
    expect(store.totalWeight()).toBe(100);
    expect(store.isWeightValid()).toBe(true);
  });

  it('createDraft crea un borrador y actualiza selección y lista', async () => {
    const reqDto: CreateRubricDraftRequest = {
      templateVersionId: 'tpl-1',
      name: 'Rúbrica desde plantilla'
    };

    const promise = store.createDraft(reqDto);

    // 1. POST createDraft
    const reqPost = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics') && r.method === 'POST'
    );
    reqPost.flush(mockDetail);
    await new Promise((r) => setTimeout(r, 0));

    // 2. GET loadRubrics
    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics') && r.method === 'GET'
    );
    reqList.flush({ items: [mockDraftSummary] });
    await new Promise((r) => setTimeout(r, 0));

    // 3. GET selectRubric
    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1') && r.method === 'GET'
    );
    reqDetail.flush(mockDetail);

    const result = await promise;
    expect(result).toEqual(mockDetail);
    expect(store.selectedRubric()).toEqual(mockDetail);
  });

  it('updateDimensions arroja error si no hay rúbrica seleccionada con el id indicado', async () => {
    await expect(store.updateDimensions('rub-inexistente', [])).rejects.toThrow(
      'No hay una rúbrica seleccionada para guardar dimensiones'
    );
  });

  it('updateDimensions guarda dimensiones con PATCH enviando If-Match revision', async () => {
    // Primero seleccionamos
    const selPromise = store.selectRubric('rub-1');
    controller.expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')).flush(mockDetail);
    await selPromise;

    const updatedDetail: RubricVersion = {
      ...mockDetail,
      revision: 2
    };

    const updatePromise = store.updateDimensions('rub-1', mockDimensions);

    const patchReq = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1') && r.method === 'PATCH'
    );
    expect(patchReq.request.headers.get('If-Match')).toBe('1');
    patchReq.flush(updatedDetail);

    await updatePromise;
    expect(store.selectedRubric()?.revision).toBe(2);
  });

  it('publish arroja error si los pesos no suman 100', async () => {
    // Rúbrica con dimensiones que suman 50
    const invalidRubric: RubricVersion = {
      ...mockDetail,
      dimensions: [mockDimensions[0]]
    };

    const selPromise = store.selectRubric('rub-1');
    controller.expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')).flush(invalidRubric);
    await selPromise;

    await expect(store.publish('rub-1')).rejects.toThrow(
      'La suma de pesos de las dimensiones debe ser exactamente 100%'
    );
  });

  it('publish publica exitosamente si los pesos suman 100', async () => {
    const selPromise = store.selectRubric('rub-1');
    controller.expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')).flush(mockDetail);
    await selPromise;

    const publishPromise = store.publish('rub-1');

    const pubReq = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1/publish')
    );
    pubReq.flush({});
    await new Promise((r) => setTimeout(r, 0));

    // selectRubric
    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')
    );
    reqDetail.flush({ ...mockDetail, state: 'PUBLISHED' });
    await new Promise((r) => setTimeout(r, 0));

    // loadRubrics
    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics')
    );
    reqList.flush({ items: [mockPublishedSummary] });

    await publishPromise;
    expect(store.selectedRubric()?.state).toBe('PUBLISHED');
  });

  it('createNextVersion clona la versión y actualiza la lista', async () => {
    const nextVer: RubricVersion = {
      ...mockDetail,
      id: 'rub-2',
      version: 2
    };

    const promise = store.createNextVersion('rub-1');

    const reqPost = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1/next-version')
    );
    reqPost.flush(nextVer);
    await new Promise((r) => setTimeout(r, 0));

    // loadRubrics
    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics')
    );
    reqList.flush({ items: [mockDraftSummary] });
    await new Promise((r) => setTimeout(r, 0));

    // selectRubric
    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-2')
    );
    reqDetail.flush(nextVer);

    const res = await promise;
    expect(res).toEqual(nextVer);
    expect(store.selectedRubric()?.id).toBe('rub-2');
  });

  it('registra el error al fallar loadRubrics', async () => {
    const promise = store.loadRubrics();
    controller
      .expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics'))
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.error()).toBeTruthy();
  });

  it('deja la lista de plantillas vacía cuando falla loadTemplates', async () => {
    const promise = store.loadTemplates();
    controller
      .expectOne((r) => r.url.endsWith('/rubric-templates'))
      .flush({ detail: 'boom' }, { status: 503, statusText: 'Service Unavailable' });

    await promise;

    expect(store.templates()).toEqual([]);
  });

  it('tolera dimensiones sin peso declarado al calcular totalWeight', async () => {
    const withoutWeight: RubricVersion = {
      ...mockDetail,
      dimensions: [{ ...mockDimensions[0], weight: undefined as unknown as number }]
    };

    const promise = store.selectRubric('rub-1');
    controller.expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-1')).flush(withoutWeight);
    await promise;

    expect(store.totalWeight()).toBe(0);
  });

  it('registra el error al fallar selectRubric', async () => {
    const promise = store.selectRubric('rub-missing');
    controller
      .expectOne((r) => r.url.endsWith('/courses/curso-rubric-999/rubrics/rub-missing'))
      .flush({ detail: 'not found' }, { status: 404, statusText: 'Not Found' });

    await promise;

    expect(store.selectedRubric()).toBeNull();
    expect(store.error()).toBeTruthy();
  });
});
