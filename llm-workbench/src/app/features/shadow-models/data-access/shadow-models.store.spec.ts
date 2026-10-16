import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  CreateProviderCredentialRequest,
  DiscoveredModel,
  FunctionAssignment,
  ModelDeployment,
  ProviderCredentialSummary,
  ProviderDescriptor,
  ShadowRun,
  StartShadowRunRequest
} from '../models/shadow-models.models';
import { ShadowModelsApiService } from './shadow-models-api.service';
import { ADMIN_REQUIRED_MESSAGE, ShadowModelsStore } from './shadow-models.store';

describe('ShadowModelsStore', () => {
  let store: ShadowModelsStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockCandidateDeployment: ModelDeployment = {
    id: 'dep-1',
    providerKey: 'openai',
    modelId: 'gpt-4o-mini',
    state: 'READY',
    evaluatorState: 'CANDIDATE',
    calibrationTarget: false,
    createdAt: '2026-01-01T00:00:00Z'
  };

  const mockActiveDeployment: ModelDeployment = {
    id: 'dep-2',
    providerKey: 'openai',
    modelId: 'gpt-4o',
    state: 'READY',
    evaluatorState: 'ACTIVE',
    calibrationTarget: true,
    createdAt: '2026-01-01T00:00:00Z'
  };

  const mockShadowRun: ShadowRun = {
    id: 'run-1',
    courseId: 'course-shadow-101',
    baselineRubricVersionId: 'rub-base',
    candidateRubricVersionId: 'rub-cand',
    source: 'GOLDEN_SET',
    goldenSetVersionId: 'gs-1',
    sampleSize: 10,
    divergenceThreshold: 5,
    state: 'COMPLETED',
    progress: 100,
    summary: null,
    failureCode: null,
    createdByUserId: 'user-1',
    createdAt: '2026-01-01T00:00:00Z',
    startedAt: '2026-01-01T00:00:01Z',
    finishedAt: '2026-01-01T00:00:05Z'
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        ShadowModelsApiService,
        ShadowModelsStore
      ]
    });

    store = TestBed.inject(ShadowModelsStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('course-shadow-101');
  });

  afterEach(() => {
    controller.verify();
  });

  it('inicia con estado inicial por defecto', () => {
    expect(store.models()).toEqual([]);
    expect(store.candidateModels()).toEqual([]);
    expect(store.providers()).toEqual([]);
    expect(store.calibrationTarget()).toBeNull();
    expect(store.evaluatorAssignment()).toBeNull();
    expect(store.tutorAssignment()).toBeNull();
    expect(store.shadowRuns()).toEqual([]);
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
  });

  it('loadModels carga modelos y objetivo de calibración, filtrando candidateModels', async () => {
    const promise = store.loadModels();
    expect(store.loading()).toBe(true);

    const reqList = controller.expectOne((r) => r.url.endsWith('/admin/evaluator-models'));
    reqList.flush([mockCandidateDeployment, mockActiveDeployment]);

    await Promise.resolve();

    const reqTarget = controller.expectOne((r) =>
      r.url.endsWith('/admin/evaluator-models/calibration-target')
    );
    reqTarget.flush(mockActiveDeployment);

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.models().length).toBe(2);
    expect(store.candidateModels()).toEqual([mockCandidateDeployment]);
    expect(store.calibrationTarget()).toEqual(mockActiveDeployment);
  });

  it('selectTarget selecciona objetivo de calibración y recarga modelos', async () => {
    const promise = store.selectTarget('dep-1');

    const reqSelect = controller.expectOne((req) =>
      req.url.endsWith('/admin/evaluator-models/dep-1/select-for-calibration') && req.method === 'POST'
    );
    reqSelect.flush(mockCandidateDeployment);

    await Promise.resolve();

    const reqList = controller.expectOne((req) =>
      req.url.endsWith('/admin/evaluator-models') && req.method === 'GET'
    );
    reqList.flush([mockCandidateDeployment]);

    await Promise.resolve();

    const reqTarget = controller.expectOne((req) =>
      req.url.endsWith('/admin/evaluator-models/calibration-target') && req.method === 'GET'
    );
    reqTarget.flush(mockCandidateDeployment);

    await promise;

    expect(store.calibrationTarget()).toEqual(mockCandidateDeployment);
  });

  it('loadAssignments carga asignaciones de evaluator y tutor', async () => {
    const evAssignment: FunctionAssignment = { modelDeploymentId: 'dep-1' };
    const tuAssignment: FunctionAssignment = { modelDeploymentId: 'dep-2' };

    const promise = store.loadAssignments();

    const reqEv = controller.expectOne((r) => r.url.endsWith('/model-assignments/evaluator'));
    reqEv.flush(evAssignment);

    await Promise.resolve();

    const reqTu = controller.expectOne((r) => r.url.endsWith('/model-assignments/tutor'));
    reqTu.flush(tuAssignment);

    await promise;

    expect(store.evaluatorAssignment()).toEqual(evAssignment);
    expect(store.tutorAssignment()).toEqual(tuAssignment);
  });

  it('setAssignment asigna modelo a evaluador y tutor', async () => {
    const evAssignment: FunctionAssignment = { modelDeploymentId: 'dep-1' };

    const promise = store.setAssignment('evaluator', 'dep-1', 'idem-1');

    const req = controller.expectOne((r) => r.url.endsWith('/model-assignments/evaluator'));
    expect(req.request.method).toBe('PUT');
    req.flush(evAssignment);

    await promise;

    expect(store.evaluatorAssignment()).toEqual(evAssignment);
  });

  it('loadShadowRuns carga corridas del curso y startShadowRun inicia corrida', async () => {
    const promiseLoad = store.loadShadowRuns();

    const reqLoad = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-shadow-101/shadow-runs')
    );
    reqLoad.flush([mockShadowRun]);

    await promiseLoad;

    expect(store.shadowRuns()).toEqual([mockShadowRun]);

    const request: StartShadowRunRequest = {
      candidateRubricVersionId: 'rub-cand',
      source: 'GOLDEN_SET'
    };

    const promiseStart = store.startShadowRun(request);

    const reqStart = controller.expectOne((req) =>
      req.url.endsWith('/courses/course-shadow-101/shadow-runs') && req.method === 'POST'
    );
    reqStart.flush(mockShadowRun);

    await Promise.resolve();

    const reqReload = controller.expectOne((req) =>
      req.url.endsWith('/courses/course-shadow-101/shadow-runs') && req.method === 'GET'
    );
    reqReload.flush([mockShadowRun]);

    const res = await promiseStart;
    expect(res).toEqual(mockShadowRun);
  });

  it('loadProviders carga lista de proveedores instalados', async () => {
    const provider: ProviderDescriptor = {
      key: 'fake',
      displayName: 'Fake Provider',
      adapterVersion: '1.0',
      credentialFields: [],
      capabilities: {
        modelDiscovery: false,
        streaming: false,
        structuredJson: false,
        seed: false,
        temperature: false,
        topP: false,
        topK: false,
        providerFingerprint: false
      }
    };

    const promise = store.loadProviders();

    const req = controller.expectOne((r) => r.url.endsWith('/admin/providers'));
    req.flush([provider]);

    await promise;

    expect(store.providers()).toEqual([provider]);
  });

  it('createCredential, discoverModelsFor y createDeployment gestionan el alta', async () => {
    const credReq: CreateProviderCredentialRequest = {
      providerKey: 'openai',
      displayName: 'OpenAI Test',
      configuration: {},
      secrets: { apiKey: 'key-1' }
    };
    const credSummary: ProviderCredentialSummary = {
      id: 'cred-1',
      providerKey: 'openai',
      displayName: 'OpenAI Test',
      mask: '***',
      state: 'ACTIVE',
      createdAt: '2026-01-01'
    };

    const credPromise = store.createCredential(credReq);
    const reqCred = controller.expectOne((r) => r.url.endsWith('/admin/provider-credentials'));
    reqCred.flush(credSummary);
    const credResult = await credPromise;
    expect(credResult).toEqual(credSummary);

    const discModel: DiscoveredModel = { modelId: 'gpt-4o' };
    const discPromise = store.discoverModelsFor('cred-1');
    const reqDisc = controller.expectOne((r) =>
      r.url.endsWith('/admin/provider-credentials/cred-1/discover-models')
    );
    reqDisc.flush([discModel]);
    const discResult = await discPromise;
    expect(discResult).toEqual([discModel]);

    const depPromise = store.createDeployment('cred-1', 'gpt-4o', 1);
    const reqDep = controller.expectOne((req) =>
      req.url.endsWith('/admin/provider-credentials/cred-1/deployments') && req.method === 'POST'
    );
    reqDep.flush(mockActiveDeployment);

    await Promise.resolve();

    // createDeployment triggers this.loadModels()
    const reqList = controller.expectOne((req) =>
      req.url.endsWith('/admin/evaluator-models') && req.method === 'GET'
    );
    reqList.flush([mockActiveDeployment]);

    await Promise.resolve();

    const reqTarget = controller.expectOne((req) =>
      req.url.endsWith('/admin/evaluator-models/calibration-target') && req.method === 'GET'
    );
    reqTarget.flush(mockActiveDeployment);

    const depResult = await depPromise;
    expect(depResult).toEqual(mockActiveDeployment);
  });

  it('testModel devuelve la respuesta del modelo', async () => {
    const promise = store.testModel('cred-1', 'gpt-4o');
    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/provider-credentials/cred-1/test-model')
    );
    req.flush({ text: 'conexión operativa', inputTokens: 5, outputTokens: 3 });

    expect((await promise).text).toBe('conexión operativa');
  });

  it('testModel propaga el error del backend', async () => {
    const promise = store.testModel('cred-1', 'gpt-4o');
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials/cred-1/test-model'))
      .flush({ detail: 'cuota agotada' }, { status: 429, statusText: 'Too Many Requests' });

    await expect(promise).rejects.toMatchObject({ status: 429 });
  });

  it('loadModels explica que falta rol de administrador cuando el backend responde 403', async () => {
    const promise = store.loadModels();
    controller
      .expectOne((r) => r.url.endsWith('/admin/evaluator-models'))
      .flush({ detail: 'forbidden' }, { status: 403, statusText: 'Forbidden' });
    await promise;

    expect(store.error()).toBe(ADMIN_REQUIRED_MESSAGE);
    expect(store.error()).toContain('Admin de plataforma');
    expect(store.models()).toEqual([]);
  });

  it('loadModels conserva el mensaje original ante otros errores', async () => {
    const promise = store.loadModels();
    controller
      .expectOne((r) => r.url.endsWith('/admin/evaluator-models'))
      .flush('boom', { status: 503, statusText: 'Service Unavailable' });
    await promise;

    expect(store.error()).not.toBe(ADMIN_REQUIRED_MESSAGE);
    expect(store.error()).toContain('503');
  });

  it('loadAssignments deja null ambas asignaciones cuando el backend falla', async () => {
    const promise = store.loadAssignments();
    controller
      .expectOne((r) => r.url.endsWith('/model-assignments/evaluator'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await Promise.resolve();
    controller
      .expectOne((r) => r.url.endsWith('/model-assignments/tutor'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await promise;

    expect(store.evaluatorAssignment()).toBeNull();
    expect(store.tutorAssignment()).toBeNull();
  });

  it('setAssignment asigna el rol tutor y loadShadowRuns/loadProviders toleran errores', async () => {
    const tutorAssignment: FunctionAssignment = { modelDeploymentId: 'dep-2' };
    const assignPromise = store.setAssignment('tutor', 'dep-2', 'idem-2');
    controller.expectOne((r) => r.url.endsWith('/model-assignments/tutor')).flush(tutorAssignment);
    await assignPromise;
    expect(store.tutorAssignment()).toEqual(tutorAssignment);

    const runsPromise = store.loadShadowRuns();
    controller
      .expectOne((r) => r.url.endsWith('/courses/course-shadow-101/shadow-runs'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await runsPromise;
    expect(store.shadowRuns()).toEqual([]);

    const providersPromise = store.loadProviders();
    controller
      .expectOne((r) => r.url.endsWith('/admin/providers'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await providersPromise;
    expect(store.providers()).toEqual([]);
  });

  it('propaga y registra los errores de alta de credencial, discovery y deployment', async () => {
    const credPromise = store.createCredential({
      providerKey: 'openai',
      displayName: 'X',
      configuration: {},
      secrets: {}
    });
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await expect(credPromise).rejects.toBeTruthy();
    expect(store.error()).toContain('Http failure');

    const discoverPromise = store.discoverModelsFor('cred-1');
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials/cred-1/discover-models'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await expect(discoverPromise).resolves.toEqual([]);

    const deployPromise = store.createDeployment('cred-1', 'gpt-4o', 1);
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials/cred-1/deployments'))
      .flush({ detail: 'x' }, { status: 500, statusText: 'error' });
    await expect(deployPromise).rejects.toBeTruthy();
    expect(store.error()).toContain('Http failure');
  });
});

describe('ShadowModelsStore · errores sin forma HTTP', () => {
  afterEach(() => TestBed.resetTestingModule());

  function isolated() {
    const fakeApi = {
      listEvaluatorModels: () => throwError(() => ({})),
      getCalibrationTarget: () => throwError(() => ({})),
      selectCalibrationTarget: () => throwError(() => ({})),
      getFunctionAssignment: () => throwError(() => ({})),
      setFunctionAssignment: () => throwError(() => ({})),
      listShadowRuns: () => throwError(() => ({})),
      startShadowRun: () => throwError(() => ({})),
      listProviders: () => throwError(() => ({})),
      createProviderCredential: () => throwError(() => ({})),
      discoverModels: () => throwError(() => ({})),
      testModel: () => throwError(() => ({})),
      createModelDeployment: () => throwError(() => ({}))
    };
    TestBed.configureTestingModule({
      providers: [
        { provide: ShadowModelsApiService, useValue: fakeApi },
        { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } },
        ShadowModelsStore
      ]
    });
    return TestBed.inject(ShadowModelsStore);
  }

  it('usa los mensajes por defecto cuando el error no expone status ni message', async () => {
    const store = isolated();

    await store.loadModels();
    expect(store.error()).toBe('Error al cargar modelos');

    await expect(store.createCredential({ providerKey: 'x', displayName: 'y', configuration: {}, secrets: {} }))
      .rejects.toEqual({});
    expect(store.error()).toBe('Error al registrar la credencial');

    await expect(store.createDeployment('cred-1', 'gpt-4o', 1)).rejects.toEqual({});
    expect(store.error()).toBe('Error al registrar el modelo');
  });
});
