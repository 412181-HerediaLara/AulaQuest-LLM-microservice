import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  CourseGoldenSetView,
  CreateGoldenSetDraftRequest,
  GoldenSetCaseInput,
  GoldenSetDetail,
  ImportBatch,
  SyntheticCaseRequest
} from '../models/golden-set.models';
import { GoldenSetApiService } from './golden-set-api.service';
import { GoldenSetStore } from './golden-set.store';

describe('GoldenSetStore', () => {
  let store: GoldenSetStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockSet: CourseGoldenSetView = {
    id: 'gs-1',
    familyId: 'fam-1',
    name: 'Set de Prueba',
    version: 1,
    state: 'DRAFT',
    cases: []
  };

  const mockPublishedSet: CourseGoldenSetView = {
    ...mockSet,
    id: 'gs-pub',
    state: 'PUBLISHED'
  };

  const mockDetail: GoldenSetDetail = {
    id: 'gs-1',
    familyId: 'fam-1',
    name: 'Set de Prueba',
    version: 1,
    state: 'DRAFT',
    cases: []
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        GoldenSetApiService,
        GoldenSetStore
      ]
    });

    store = TestBed.inject(GoldenSetStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('curso-test-101');
  });

  afterEach(() => {
    controller.verify();
  });

  it('inicia con estado vacío', () => {
    expect(store.sets()).toEqual([]);
    expect(store.selectedDetail()).toBeNull();
    expect(store.publishedSets()).toEqual([]);
    expect(store.draftSets()).toEqual([]);
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
  });

  it('loadSets carga la lista y clasifica publishedSets y draftSets', async () => {
    const promise = store.loadSets();
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets')
    );
    expect(req.request.method).toBe('GET');
    req.flush({ items: [mockSet, mockPublishedSet] });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.sets().length).toBe(2);
    expect(store.draftSets()).toEqual([mockSet]);
    expect(store.publishedSets()).toEqual([mockPublishedSet]);
    expect(store.error()).toBeNull();
  });

  it('loadSets maneja errores de red', async () => {
    const promise = store.loadSets();
    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets')
    );
    req.flush('Error interno', { status: 500, statusText: 'Server Error' });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.sets()).toEqual([]);
    expect(store.error()).toBeTruthy();
  });

  it('selectSet carga el detalle de un golden set', async () => {
    const promise = store.selectSet('gs-1');
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1')
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockDetail);

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.selectedDetail()).toEqual(mockDetail);
  });

  it('loadDetailsBatch limita cada request al máximo aceptado por el backend', async () => {
    const ids = Array.from({ length: 101 }, (_unused, index) => `gs-${index}`);
    const promise = store.loadDetailsBatch(ids);
    const requests = controller.match((request) =>
      request.url.endsWith('/courses/curso-test-101/golden-sets/details:batch')
    );
    expect(requests).toHaveLength(2);
    expect(requests.map((request) => request.request.body.version_ids.length)).toEqual([100, 1]);
    requests[0].flush({ items: [] });
    requests[1].flush({ items: [mockDetail] });
    await expect(promise).resolves.toEqual([mockDetail]);
  });

  it('createDraft crea un nuevo borrador y recarga la lista', async () => {
    const request: CreateGoldenSetDraftRequest = {
      name: 'Nuevo Borrador'
    };

    const promise = store.createDraft(request);

    const reqCreate = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets') && r.method === 'POST'
    );
    reqCreate.flush(mockSet);
    await new Promise((r) => setTimeout(r, 0));

    // Al crear llama a loadSets()
    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets') && r.method === 'GET'
    );
    reqList.flush({ items: [mockSet] });

    const created = await promise;

    expect(created).toEqual(mockSet);
    expect(store.sets()).toEqual([mockSet]);
  });

  it('addCase agrega un caso y refresca detalle y lista', async () => {
    const caseInput: GoldenSetCaseInput = {
      transcript: [{ role: 'STUDENT', content: 'Código respuesta' }],
      author: 'docente-1',
      referenceScores: { dim1: 90 }
    };

    const promise = store.addCase('gs-1', caseInput);

    const reqAdd = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1/cases')
    );
    reqAdd.flush({ id: 'case-1' });
    await new Promise((r) => setTimeout(r, 0));

    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1')
    );
    reqDetail.flush(mockDetail);
    await new Promise((r) => setTimeout(r, 0));

    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets')
    );
    reqList.flush({ items: [mockSet] });

    await promise;

    expect(store.selectedDetail()).toEqual(mockDetail);
  });

  it('updateCase actualiza un caso y refresca detalle y lista', async () => {
    const caseInput: GoldenSetCaseInput = {
      transcript: [{ role: 'TUTOR', content: 'Nueva respuesta' }],
      author: 'docente-1',
      referenceScores: { dim1: 70 }
    };

    const promise = store.updateCase('gs-1', 'case-1', caseInput);

    const reqUpdate = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1/cases/case-1') && r.method === 'PATCH'
    );
    reqUpdate.flush({ id: 'case-1' });
    await new Promise((r) => setTimeout(r, 0));

    controller.expectOne((r) => r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1')).flush(mockDetail);
    await new Promise((r) => setTimeout(r, 0));
    controller.expectOne((r) => r.url.endsWith('/courses/curso-test-101/golden-sets')).flush({ items: [mockSet] });

    await promise;
    expect(store.selectedDetail()).toEqual(mockDetail);
  });

  it('publish publica la versión y refresca detalle y lista', async () => {
    const promise = store.publish('gs-1');

    const reqPublish = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1/publish')
    );
    reqPublish.flush({});
    await new Promise((r) => setTimeout(r, 0));

    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1')
    );
    reqDetail.flush({ ...mockDetail, state: 'PUBLISHED' });
    await new Promise((r) => setTimeout(r, 0));

    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets')
    );
    reqList.flush({ items: [{ ...mockSet, state: 'PUBLISHED' }] });

    await promise;

    expect(store.selectedDetail()?.state).toBe('PUBLISHED');
  });

  it('loadEligibleInteractions carga interacciones o deja array vacío en error', async () => {
    const promise1 = store.loadEligibleInteractions();
    const req1 = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/eligible-interactions')
    );
    req1.flush({
      items: [
        {
          interactionId: 'ei-1',
          interactionSummary: 'Resumen',
          challengeId: 'ch-1',
          challengeName: 'Desafío 1'
        }
      ]
    });
    await promise1;
    expect(store.eligibleInteractions().length).toBe(1);

    // Fallo controlado
    const promise2 = store.loadEligibleInteractions();
    const req2 = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/eligible-interactions')
    );
    req2.flush('Error', { status: 500, statusText: 'Error' });
    await promise2;
    expect(store.eligibleInteractions()).toEqual([]);
  });

  it('generateSyntheticCase delega en api.generateSyntheticCase', async () => {
    const payload: SyntheticCaseRequest = { count: 2 };
    const promise = store.generateSyntheticCase(payload);

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/synthetic-golden-set-cases')
    );
    req.flush({ id: 'p-1', state: 'PENDING', items: [] });

    const res = await promise;
    expect(res).toEqual({ id: 'p-1', state: 'PENDING', items: [] });
  });

  it('createAndValidateBatch crea y valida un lote de importación', async () => {
    const mockBatch: ImportBatch = {
      id: 'batch-1',
      goldenSetVersionId: 'gs-1',
      format: 'JSON',
      rows: 1,
      state: 'READY'
    };

    const promise = store.createAndValidateBatch('gs-1', 'JSON', [{ col: 1 }], 'key-1');

    const reqCreate = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-set-imports')
    );
    reqCreate.flush({ id: 'batch-1', status: 'PENDING' });
    await new Promise((r) => setTimeout(r, 0));

    const reqValidate = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-set-imports/batch-1/validate')
    );
    reqValidate.flush(mockBatch);

    const validated = await promise;
    expect(validated).toEqual(mockBatch);
    expect(store.currentBatch()).toEqual(mockBatch);
  });

  it('commitBatch confirma lote y actualiza detalle y lista', async () => {
    const promise = store.commitBatch('batch-1', 'gs-1');

    const reqCommit = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-set-imports/batch-1/commit')
    );
    reqCommit.flush(null);
    await new Promise((r) => setTimeout(r, 0));

    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets/gs-1')
    );
    reqDetail.flush(mockDetail);
    await new Promise((r) => setTimeout(r, 0));

    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-test-101/golden-sets')
    );
    reqList.flush({ items: [mockSet] });

    await promise;

    expect(store.currentBatch()).toBeNull();
  });
});

describe('GoldenSetStore · errores sin mensaje', () => {
  afterEach(() => TestBed.resetTestingModule());

  function setupWithApi(failing: 'list' | 'detail') {
    const api = {
      listGoldenSets: () => (failing === 'list' ? throwError(() => 'sin-detalle') : throwError(() => new Error('detalle'))),
      getGoldenSetDetail: () => (failing === 'detail' ? throwError(() => 'sin-detalle') : throwError(() => new Error('detalle')))
    };
    TestBed.configureTestingModule({
      providers: [
        { provide: GoldenSetApiService, useValue: api },
        { provide: WorkbenchContextStore, useValue: { courseId: () => 'c1' } },
        GoldenSetStore
      ]
    });
    return TestBed.inject(GoldenSetStore);
  }

  it('usa el mensaje de respaldo al cargar la lista si el error no trae mensaje', async () => {
    const store = setupWithApi('list');
    await store.loadSets();
    expect(store.error()).toBe('Error al cargar Golden Sets');
    expect(store.loading()).toBe(false);
  });

  it('usa el mensaje de respaldo al seleccionar un set si el error no trae mensaje', async () => {
    const store = setupWithApi('detail');
    await store.selectSet('gs-1');
    expect(store.error()).toBe('Error al cargar detalle');
    expect(store.loading()).toBe(false);
  });
});
