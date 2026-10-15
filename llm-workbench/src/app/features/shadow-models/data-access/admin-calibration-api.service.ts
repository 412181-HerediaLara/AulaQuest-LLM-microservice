import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import type {
  AdminAuditQuery,
  AdminDraftMetadata,
  AdminDraftPage,
  CalibrationAuditPage,
  CalibrationVerificationPolicy,
  ConfigureInstitutionalProfileRequest,
  GatewayCallRecord,
  GatewayBudgetFunction,
  GatewayBudgetPolicy,
  GatewayUsageReport,
  InstitutionalCalibrationRun,
  InstitutionalProfile,
  InstitutionalRunDetail,
  UpdateVerificationPolicyRequest,
  UpdateGatewayBudgetPolicyRequest
} from '../models/admin-calibration.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

@Injectable({ providedIn: 'root' })
export class AdminCalibrationApiService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.baseUrl;

  listAdminDrafts(reason: string, page = 0, size = 20): Observable<AdminDraftPage> {
    const params = new HttpParams()
      .set('reason', reason.trim())
      .set('page', page)
      .set('size', size);
    return this.http.get<AdminDraftPage>(`${this.base}/admin/calibration-drafts`, { params });
  }

  getAdminDraft(draftId: string, reason: string): Observable<AdminDraftMetadata> {
    const params = new HttpParams().set('reason', reason.trim());
    return this.http.get<AdminDraftMetadata>(
      `${this.base}/admin/calibration-drafts/${encodeURIComponent(draftId)}`,
      { params }
    );
  }

  listAuditEvents(query: AdminAuditQuery): Observable<CalibrationAuditPage> {
    let params = new HttpParams()
      .set('reason', query.reason.trim())
      .set('page', query.page)
      .set('size', query.size);
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    if (query.action) params = params.set('action', query.action);
    return this.http.get<CalibrationAuditPage>(`${this.base}/admin/audit-events`, { params });
  }

  getInstitutionalProfile(): Observable<InstitutionalProfile> {
    return this.http.get<InstitutionalProfile>(`${this.base}/admin/institutional-calibration/profile`);
  }

  configureInstitutionalProfile(request: ConfigureInstitutionalProfileRequest): Observable<void> {
    return this.http.post<void>(`${this.base}/admin/institutional-calibration/profile`, request);
  }

  listInstitutionalRuns(): Observable<readonly InstitutionalCalibrationRun[]> {
    return this.http
      .get<readonly InstitutionalCalibrationRun[] | ItemsPage<InstitutionalCalibrationRun>>(
        `${this.base}/admin/institutional-calibration/runs`
      )
      .pipe(map((res) => (Array.isArray(res) ? res : (res as ItemsPage<InstitutionalCalibrationRun>).items ?? [])));
  }

  createInstitutionalRun(idempotencyKey: string): Observable<InstitutionalCalibrationRun> {
    return this.http.post<InstitutionalCalibrationRun>(
      `${this.base}/admin/institutional-calibration/runs`,
      {},
      { headers: { 'Idempotency-Key': idempotencyKey } }
    );
  }

  getInstitutionalRun(runId: string): Observable<InstitutionalRunDetail> {
    return this.http.get<InstitutionalRunDetail>(
      `${this.base}/admin/institutional-calibration/runs/${encodeURIComponent(runId)}`
    );
  }

  getVerificationPolicy(courseId: string): Observable<CalibrationVerificationPolicy> {
    const params = new HttpParams().set('course_id', courseId);
    return this.http.get<CalibrationVerificationPolicy>(
      `${this.base}/admin/calibration-verification-policy`,
      { params }
    );
  }

  updateVerificationPolicy(
    request: UpdateVerificationPolicyRequest,
    idempotencyKey: string
  ): Observable<CalibrationVerificationPolicy> {
    return this.http.put<CalibrationVerificationPolicy>(
      `${this.base}/admin/calibration-verification-policy`,
      request,
      { headers: { 'Idempotency-Key': idempotencyKey } }
    );
  }

  getGatewayUsage(): Observable<GatewayUsageReport> {
    return this.http.get<GatewayUsageReport>(`${this.base}/admin/gateway/usage`);
  }

  getGatewayCalls(limit = 50): Observable<readonly GatewayCallRecord[]> {
    const params = new HttpParams().set('limit', limit);
    return this.http.get<readonly GatewayCallRecord[]>(`${this.base}/admin/gateway/calls`, { params });
  }

  listGatewayBudgetPolicies(): Observable<readonly GatewayBudgetPolicy[]> {
    return this.http.get<readonly GatewayBudgetPolicy[]>(`${this.base}/admin/gateway/budget-policies`);
  }

  updateGatewayBudgetPolicy(
    functionKey: GatewayBudgetFunction,
    request: UpdateGatewayBudgetPolicyRequest
  ): Observable<GatewayBudgetPolicy> {
    return this.http.put<GatewayBudgetPolicy>(
      `${this.base}/admin/gateway/budget-policies/${functionKey}`,
      request
    );
  }
}
