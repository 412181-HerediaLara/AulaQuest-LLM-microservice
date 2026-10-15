import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type {
  AdminAuditQuery,
  AdminDraftMetadata,
  AdminDraftPage,
  CalibrationAuditPage,
  CalibrationVerificationPolicy,
  ConfigureInstitutionalProfileRequest,
  GatewayCallRecord,
  GatewayUsageReport,
  InstitutionalCalibrationRun,
  InstitutionalProfile,
  InstitutionalRunDetail,
  UpdateVerificationPolicyRequest
} from '../models/admin-calibration.models';
import { wireCaseInterceptor } from '../../../core/http/wire-case.interceptor';
import { AdminCalibrationApiService } from './admin-calibration-api.service';

describe('AdminCalibrationApiService', () => {
  let service: AdminCalibrationApiService;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([wireCaseInterceptor])), provideHttpClientTesting(), AdminCalibrationApiService]
    });
    service = TestBed.inject(AdminCalibrationApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('1. listAdminDrafts envía query params reason, page y size', () => {
    const mockPage: AdminDraftPage = {
      items: [],
      page: 0,
      size: 20,
      totalElements: 0
    };

    let result: AdminDraftPage | undefined;
    service.listAdminDrafts('Motivo auditoria', 1, 10).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/calibration-drafts') &&
      r.params.get('reason') === 'Motivo auditoria' &&
      r.params.get('page') === '1' &&
      r.params.get('size') === '10'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockPage);

    expect(result).toEqual(mockPage);
  });

  it('2. getAdminDraft envía query param reason', () => {
    const mockDraft: AdminDraftMetadata = {
      draftId: 'd-1',
      courseId: 'c-1',
      challengeId: null,
      targetType: 'RUBRIC',
      revision: 1,
      state: 'DRAFT',
      createdAt: '2026-01-01',
      updatedAt: '2026-01-01'
    };

    let result: AdminDraftMetadata | undefined;
    service.getAdminDraft('d-1', 'Auditoria').subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/calibration-drafts/d-1') &&
      r.params.get('reason') === 'Auditoria'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockDraft);

    expect(result).toEqual(mockDraft);
  });

  it('3. listAuditEvents incluye filtros opcionales de query', () => {
    const query: AdminAuditQuery = {
      reason: 'Audit check',
      from: '2026-01-01T00:00:00Z',
      to: '2026-01-02T00:00:00Z',
      action: 'CALIBRATION_RUN',
      page: 0,
      size: 15
    };
    const mockPage: CalibrationAuditPage = {
      items: [],
      page: 0,
      size: 15,
      totalElements: 0
    };

    let result: CalibrationAuditPage | undefined;
    service.listAuditEvents(query).subscribe((res) => {
      result = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/audit-events') &&
      r.params.get('reason') === 'Audit check' &&
      r.params.get('from') === '2026-01-01T00:00:00Z' &&
      r.params.get('to') === '2026-01-02T00:00:00Z' &&
      r.params.get('action') === 'CALIBRATION_RUN' &&
      r.params.get('page') === '0' &&
      r.params.get('size') === '15'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockPage);

    expect(result).toEqual(mockPage);
  });

  it('4. getInstitutionalProfile y configureInstitutionalProfile gestionan el perfil', () => {
    const profile: InstitutionalProfile = {
      goldenSetVersionId: 'gs-1',
      rubricVersionId: 'rub-1'
    };

    let result: InstitutionalProfile | undefined;
    service.getInstitutionalProfile().subscribe((res) => {
      result = res;
    });

    const reqGet = controller.expectOne((r) =>
      r.url.endsWith('/admin/institutional-calibration/profile')
    );
    expect(reqGet.request.method).toBe('GET');
    reqGet.flush(profile);
    expect(result).toEqual(profile);

    const configReq: ConfigureInstitutionalProfileRequest = {
      golden_set_version_id: 'gs-1',
      rubric_version_id: 'rub-1'
    };
    service.configureInstitutionalProfile(configReq).subscribe();
    const reqPost = controller.expectOne((r) =>
      r.url.endsWith('/admin/institutional-calibration/profile')
    );
    expect(reqPost.request.method).toBe('POST');
    expect(reqPost.request.body).toEqual(configReq);
    reqPost.flush(null);
  });

  it('5. listInstitutionalRuns, createInstitutionalRun y getInstitutionalRun', () => {
    const mockRun: InstitutionalCalibrationRun = {
      id: 'irun-1',
      stage: 'COMPLETED',
      state: 'PASSED',
      progress: 100,
      createdAt: '2026-01-01'
    };

    let listRes: readonly InstitutionalCalibrationRun[] | undefined;
    service.listInstitutionalRuns().subscribe((res) => {
      listRes = res;
    });
    const reqList = controller.expectOne((r) =>
      r.url.endsWith('/admin/institutional-calibration/runs')
    );
    expect(reqList.request.method).toBe('GET');
    reqList.flush([mockRun]);
    expect(listRes).toEqual([mockRun]);

    service.createInstitutionalRun('idem-inst-1').subscribe();
    const reqCreate = controller.expectOne((r) =>
      r.url.endsWith('/admin/institutional-calibration/runs')
    );
    expect(reqCreate.request.method).toBe('POST');
    expect(reqCreate.request.headers.get('Idempotency-Key')).toBe('idem-inst-1');
    reqCreate.flush(mockRun);

    const detail: InstitutionalRunDetail = {
      run: mockRun,
      dimensionErrors: { dim1: 2.5 }
    };
    let detailRes: InstitutionalRunDetail | undefined;
    service.getInstitutionalRun('irun-1').subscribe((res) => {
      detailRes = res;
    });
    const reqDetail = controller.expectOne((r) =>
      r.url.endsWith('/admin/institutional-calibration/runs/irun-1')
    );
    expect(reqDetail.request.method).toBe('GET');
    reqDetail.flush(detail);
    expect(detailRes).toEqual(detail);
  });

  it('6. getVerificationPolicy y updateVerificationPolicy gestionan la política de verificación', () => {
    const policy: CalibrationVerificationPolicy = {
      courseCohortId: 'c-1',
      enabled: true,
      intervalSeconds: 3600,
      updatedAt: '2026-01-01'
    };

    let policyRes: CalibrationVerificationPolicy | undefined;
    service.getVerificationPolicy('c-1').subscribe((res) => {
      policyRes = res;
    });
    const reqGet = controller.expectOne((r) =>
      r.url.endsWith('/admin/calibration-verification-policy') &&
      r.params.get('course_id') === 'c-1'
    );
    expect(reqGet.request.method).toBe('GET');
    reqGet.flush(policy);
    expect(policyRes).toEqual(policy);

    const updateReq: UpdateVerificationPolicyRequest = {
      course_cohort_id: 'c-1',
      enabled: false,
      interval_seconds: 7200
    };
    service.updateVerificationPolicy(updateReq, 'idem-pol-1').subscribe();
    const reqPut = controller.expectOne((r) =>
      r.url.endsWith('/admin/calibration-verification-policy')
    );
    expect(reqPut.request.method).toBe('PUT');
    expect(reqPut.request.headers.get('Idempotency-Key')).toBe('idem-pol-1');
    expect(reqPut.request.body).toEqual(updateReq);
    reqPut.flush({ ...policy, enabled: false, intervalSeconds: 7200 });
  });

  it('7. getGatewayUsage realiza GET a /admin/gateway/usage', () => {
    const mockReport = {
      by_function: [
        {
          function: 'EVALUATOR',
          calls: 10,
          errors: 0,
          input_tokens: 1000,
          output_tokens: 200,
          cost_usd: 0.05,
          avg_latency_ms: 350
        }
      ],
      budgets: []
    };

    let reportRes: GatewayUsageReport | undefined;
    service.getGatewayUsage().subscribe((res) => {
      reportRes = res;
    });

    const req = controller.expectOne((r) => r.url.endsWith('/admin/gateway/usage'));
    expect(req.request.method).toBe('GET');
    req.flush(mockReport);

    expect(reportRes).toEqual({
      byFunction: [{ function: 'EVALUATOR', calls: 10, errors: 0, inputTokens: 1000, outputTokens: 200, costUsd: 0.05, avgLatencyMs: 350 }],
      budgets: []
    });
  });

  it('8. getGatewayCalls realiza GET a /admin/gateway/calls con limit param', () => {
    const mockCalls = [
      {
        at: '2026-01-01T00:00:00Z',
        function: 'EVALUATOR',
        provider: 'openai',
        model: 'gpt-4o',
        latency_ms: 320,
        outcome: 'OK',
        input_tokens: 500,
        output_tokens: 100,
        cost_usd: 0.02,
        attempts: 1
      }
    ];

    let callsRes: readonly GatewayCallRecord[] | undefined;
    service.getGatewayCalls(25).subscribe((res) => {
      callsRes = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/admin/gateway/calls') && r.params.get('limit') === '25'
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockCalls);

    expect(callsRes).toEqual([{
      at: '2026-01-01T00:00:00Z', function: 'EVALUATOR', provider: 'openai', model: 'gpt-4o',
      latencyMs: 320, outcome: 'OK', inputTokens: 500, outputTokens: 100, costUsd: 0.02, attempts: 1
    }]);
  });

  it('omite los filtros opcionales ausentes en la auditoría y acepta corridas paginadas', () => {
    service.listAuditEvents({ reason: 'solo motivo', page: 0, size: 10 }).subscribe();
    const auditReq = controller.expectOne((r) => r.url.endsWith('/admin/audit-events'));
    expect(auditReq.request.params.has('from')).toBe(false);
    expect(auditReq.request.params.has('to')).toBe(false);
    expect(auditReq.request.params.has('action')).toBe(false);
    auditReq.flush({ items: [], page: 0, size: 10, totalElements: 0 });

    const mockRun: InstitutionalCalibrationRun = {
      id: 'irun-2',
      stage: 'COMPLETED',
      state: 'PASSED',
      progress: 100,
      createdAt: '2026-01-01'
    };
    let listRes: readonly InstitutionalCalibrationRun[] | undefined;
    service.listInstitutionalRuns().subscribe((res) => { listRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/institutional-calibration/runs'))
      .flush({ items: [mockRun] });
    expect(listRes).toEqual([mockRun]);
  });

  it('devuelve una lista vacía cuando la respuesta paginada de corridas no trae items', () => {
    let listRes: readonly InstitutionalCalibrationRun[] | undefined;
    service.listInstitutionalRuns().subscribe((res) => { listRes = res; });
    controller
      .expectOne((r) => r.url.endsWith('/admin/institutional-calibration/runs'))
      .flush({});
    expect(listRes).toEqual([]);
  });

  it('lee y actualiza políticas versionadas usando el casing camelCase de la aplicación', () => {
    let policies: readonly import('../models/admin-calibration.models').GatewayBudgetPolicy[] | undefined;
    service.listGatewayBudgetPolicies().subscribe((value) => { policies = value; });
    const get = controller.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies'));
    expect(get.request.method).toBe('GET');
    get.flush([{ policy_id: 'p-1', function_key: 'EVALUATOR', period_kind: 'UTC_DAY', max_calls: 9, max_tokens: 99, max_cost_usd: 0.5, effective_from: '2026-10-01T00:00:00Z', effective_to: null, changed_by_user_id: null, reason: 'Inicial' }]);
    expect(policies?.[0]?.maxTokens).toBe(99);
    expect(policies?.[0]?.functionKey).toBe('EVALUATOR');

    service.updateGatewayBudgetPolicy('TUTOR', { maxCalls: 10, maxTokens: 200, maxCostUsd: 1.25, reason: 'Ajuste operativo' }).subscribe();
    const put = controller.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies/TUTOR'));
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ max_calls: 10, max_tokens: 200, max_cost_usd: 1.25, reason: 'Ajuste operativo' });
    put.flush({ policy_id: 'p-2', function_key: 'TUTOR', period_kind: 'UTC_DAY', max_calls: 10, max_tokens: 200, max_cost_usd: 1.25, effective_from: '2026-10-02T00:00:00Z', effective_to: null, changed_by_user_id: 'u-1', reason: 'Ajuste operativo' });
  });
});
