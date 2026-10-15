import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type {
  CreateModelDeploymentRequest,
  CreateProviderCredentialRequest,
  DiscoveredModel,
  FunctionAssignment,
  ModelDeployment,
  ProviderCredentialSummary,
  ProviderDescriptor,
  ShadowRun,
  StartShadowRunRequest,
  TestModelResponse
} from '../models/shadow-models.models';
import { ShadowModelsApiService } from './shadow-models-api.service';

describe('ShadowModelsApiService', () => {
  let service: ShadowModelsApiService;
  let controller: HttpTestingController;

  const mockDeployment: ModelDeployment = {
    id: 'dep-1',
    providerKey: 'openai',
    modelId: 'gpt-4o',
    state: 'READY',
    evaluatorState: 'ACTIVE',
    calibrationTarget: true,
    createdAt: '2026-01-01T00:00:00Z'
  };

  const mockProvider: ProviderDescriptor = {
    key: 'openai',
    displayName: 'OpenAI',
    adapterVersion: '1.0.0',
    credentialFields: [],
    capabilities: {
      modelDiscovery: true,
      streaming: true,
      structuredJson: true,
      seed: true,
      temperature: true,
      topP: true,
      topK: false,
      providerFingerprint: true
    }
  };

  const mockShadowRun: ShadowRun = {
    id: 'run-1',
    courseId: 'course-1',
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
      providers: [provideHttpClient(), provideHttpClientTesting(), ShadowModelsApiService]
    });
    service = TestBed.inject(ShadowModelsApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('1. listEvaluatorModels realiza GET a /admin/evaluator-models', () => {
    let result: readonly ModelDeployment[] | undefined;
    service.listEvaluatorModels().subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/admin/evaluator-models'));
    expect(req.request.method).toBe('GET');
    req.flush([mockDeployment]);

    expect(result).toEqual([mockDeployment]);
  });

  it('2. getCalibrationTarget realiza GET a /admin/evaluator-models/calibration-target', () => {
    let result: ModelDeployment | null | undefined;
    service.getCalibrationTarget().subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/evaluator-models/calibration-target')
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockDeployment);

    expect(result).toEqual(mockDeployment);
  });

  it('3. selectCalibrationTarget realiza POST a /admin/evaluator-models/{id}/select-for-calibration', () => {
    let result: ModelDeployment | undefined;
    service.selectCalibrationTarget('dep-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/evaluator-models/dep-1/select-for-calibration')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush(mockDeployment);

    expect(result).toEqual(mockDeployment);
  });

  it('4. getFunctionAssignment realiza GET a /model-assignments/{functionName}', () => {
    const mockAssignment: FunctionAssignment = { modelDeploymentId: 'dep-1' };
    let result: FunctionAssignment | undefined;
    service.getFunctionAssignment('evaluator').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/model-assignments/evaluator'));
    expect(req.request.method).toBe('GET');
    req.flush(mockAssignment);

    expect(result).toEqual(mockAssignment);
  });

  it('5. setFunctionAssignment realiza PUT a /model-assignments/{functionName} con Idempotency-Key', () => {
    const mockAssignment: FunctionAssignment = { modelDeploymentId: 'dep-1' };
    let result: FunctionAssignment | undefined;
    service.setFunctionAssignment('evaluator', 'dep-1', 'idem-123').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/model-assignments/evaluator'));
    expect(req.request.method).toBe('PUT');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-123');
    expect(req.request.body).toEqual({ modelDeploymentId: 'dep-1' });
    req.flush(mockAssignment);

    expect(result).toEqual(mockAssignment);
  });

  it('6. listShadowRuns realiza GET a /courses/{courseId}/shadow-runs', () => {
    let result: readonly ShadowRun[] | undefined;
    service.listShadowRuns('course-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/shadow-runs'));
    expect(req.request.method).toBe('GET');
    req.flush({ items: [mockShadowRun] });

    expect(result).toEqual([mockShadowRun]);
  });

  it('7. startShadowRun realiza POST a /courses/{courseId}/shadow-runs', () => {
    const payload: StartShadowRunRequest = {
      candidateRubricVersionId: 'rub-cand',
      source: 'GOLDEN_SET',
      goldenSetVersionId: 'gs-1'
    };

    let result: ShadowRun | undefined;
    service.startShadowRun('course-1', payload).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/courses/course-1/shadow-runs'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockShadowRun);

    expect(result).toEqual(mockShadowRun);
  });

  it('8. listProviders realiza GET a /admin/providers', () => {
    let result: readonly ProviderDescriptor[] | undefined;
    service.listProviders().subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/admin/providers'));
    expect(req.request.method).toBe('GET');
    req.flush([mockProvider]);

    expect(result).toEqual([mockProvider]);
  });

  it('9. createProviderCredential realiza POST a /admin/provider-credentials', () => {
    const payload: CreateProviderCredentialRequest = {
      providerKey: 'openai',
      displayName: 'OpenAI Cred',
      configuration: {},
      secrets: { apiKey: 'sec-123' }
    };
    const mockSummary: ProviderCredentialSummary = {
      id: 'cred-1',
      providerKey: 'openai',
      displayName: 'OpenAI Cred',
      mask: '****',
      state: 'ACTIVE',
      createdAt: '2026-01-01T00:00:00Z'
    };

    let result: ProviderCredentialSummary | undefined;
    service.createProviderCredential(payload).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/admin/provider-credentials'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockSummary);

    expect(result).toEqual(mockSummary);
  });

  it('10. discoverModels realiza POST a /admin/provider-credentials/{id}/discover-models', () => {
    const mockModel: DiscoveredModel = { modelId: 'gpt-4o' };
    let result: readonly DiscoveredModel[] | undefined;
    service.discoverModels('cred-1').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/provider-credentials/cred-1/discover-models')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush([mockModel]);

    expect(result).toEqual([mockModel]);
  });

  it('11. createModelDeployment realiza POST a /admin/provider-credentials/{id}/deployments', () => {
    const payload: CreateModelDeploymentRequest = { modelId: 'gpt-4o', slot: 1 };
    let result: ModelDeployment | undefined;
    service.createModelDeployment('cred-1', payload).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/provider-credentials/cred-1/deployments')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockDeployment);

    expect(result).toEqual(mockDeployment);
  });

  it('12. testModel realiza POST a /admin/provider-credentials/{id}/test-model', () => {
    let result: TestModelResponse | undefined;
    service.testModel('cred-1', 'gpt-4o').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/provider-credentials/cred-1/test-model')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ modelId: 'gpt-4o' });
    const reply: TestModelResponse = { text: 'conexión operativa', inputTokens: 5, outputTokens: 3 };
    req.flush(reply);

    expect(result).toEqual(reply);
  });

  it('13. normaliza respuestas paginadas y campos legacy de los despliegues', () => {
    let modelsRes: readonly ModelDeployment[] | undefined;
    service.listEvaluatorModels().subscribe((res) => { modelsRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/evaluator-models'))
      .flush({
        items: [
          {
            id: 'dep-legacy',
            providerKey: 'openai',
            modelId: 'gpt-4o',
            state: 'READY',
            createdAt: '2026-01-01T00:00:00Z'
          }
        ]
      });
    expect(modelsRes?.[0]?.evaluatorState).toBe('READY');
    expect(modelsRes?.[0]?.calibrationTarget).toBe(false);

    let runsRes: readonly ShadowRun[] | undefined;
    service.listShadowRuns('course-1').subscribe((res) => { runsRes = res; });
    controller.expectOne((r) => r.url.endsWith('/courses/course-1/shadow-runs')).flush([mockShadowRun]);
    expect(runsRes).toEqual([mockShadowRun]);

    let providersRes: readonly ProviderDescriptor[] | undefined;
    service.listProviders().subscribe((res) => { providersRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/providers'))
      .flush({ items: [mockProvider] });
    expect(providersRes).toEqual([mockProvider]);

    let discoveredRes: readonly DiscoveredModel[] | undefined;
    service.discoverModels('cred-1').subscribe((res) => { discoveredRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials/cred-1/discover-models'))
      .flush({ items: [{ modelId: 'gpt-4o' }] });
    expect(discoveredRes).toEqual([{ modelId: 'gpt-4o' }]);
  });

  it('14. devuelve listas vacías cuando las respuestas paginadas no traen items', () => {
    let modelsRes: readonly ModelDeployment[] | undefined;
    service.listEvaluatorModels().subscribe((res) => { modelsRes = res; });
    controller.expectOne((r) => r.url.endsWith('/admin/evaluator-models')).flush({});
    expect(modelsRes).toEqual([]);

    let runsRes: readonly ShadowRun[] | undefined;
    service.listShadowRuns('course-1').subscribe((res) => { runsRes = res; });
    controller.expectOne((r) => r.url.endsWith('/courses/course-1/shadow-runs')).flush({});
    expect(runsRes).toEqual([]);

    let providersRes: readonly ProviderDescriptor[] | undefined;
    service.listProviders().subscribe((res) => { providersRes = res; });
    controller.expectOne((r) => r.url.endsWith('/admin/providers')).flush({});
    expect(providersRes).toEqual([]);

    let discoveredRes: readonly DiscoveredModel[] | undefined;
    service.discoverModels('cred-1').subscribe((res) => { discoveredRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/provider-credentials/cred-1/discover-models'))
      .flush({});
    expect(discoveredRes).toEqual([]);
  });
});
