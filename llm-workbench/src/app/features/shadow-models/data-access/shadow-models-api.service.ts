import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { DATA_SOURCE_MODE, type DataSourceMode } from '../../../core/config/data-source.token';
import type {
  CreateModelDeploymentRequest,
  CreateProviderCredentialRequest,
  DiscoveredModel,
  EvaluatorDeploymentState,
  FunctionAssignment,
  ModelDeployment,
  ProviderCredentialSummary,
  ProviderDescriptor,
  ShadowRun,
  StartShadowRunRequest,
  TestModelResponse
} from '../models/shadow-models.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

@Injectable({ providedIn: 'root' })
export class ShadowModelsApiService {
  private readonly http = inject(HttpClient);
  readonly mode: DataSourceMode = inject(DATA_SOURCE_MODE, { optional: true }) ?? 'LIVE';
  private readonly base = environment.baseUrl;

  listEvaluatorModels(): Observable<readonly ModelDeployment[]> {
    return this.http
      .get<readonly ModelDeployment[] | ItemsPage<ModelDeployment>>(`${this.base}/admin/evaluator-models`)
      .pipe(
        map((res) => (Array.isArray(res) ? res : (res as ItemsPage<ModelDeployment>).items ?? [])),
        // El backend real expone el estado del despliegue como `state`; la UI
        // (y los fixtures MOCK) lo leen como `evaluatorState`.
        map((items) =>
          items.map((m) => ({
            ...m,
            evaluatorState: m.evaluatorState ?? (m.state as EvaluatorDeploymentState),
            calibrationTarget: m.calibrationTarget ?? false
          }))
        )
      );
  }

  getCalibrationTarget(): Observable<ModelDeployment | null> {
    return this.http.get<ModelDeployment | null>(
      `${this.base}/admin/evaluator-models/calibration-target`
    );
  }

  selectCalibrationTarget(id: string): Observable<ModelDeployment> {
    return this.http.post<ModelDeployment>(
      `${this.base}/admin/evaluator-models/${id}/select-for-calibration`,
      {}
    );
  }

  getFunctionAssignment(functionName: string): Observable<FunctionAssignment> {
    return this.http.get<FunctionAssignment>(
      `${this.base}/model-assignments/${functionName}`
    );
  }

  setFunctionAssignment(
    functionName: string,
    modelDeploymentId: string,
    idempotencyKey: string
  ): Observable<FunctionAssignment> {
    return this.http.put<FunctionAssignment>(
      `${this.base}/model-assignments/${functionName}`,
      { modelDeploymentId },
      { headers: { 'Idempotency-Key': idempotencyKey } }
    );
  }

  listShadowRuns(courseId: string): Observable<readonly ShadowRun[]> {
    return this.http
      .get<readonly ShadowRun[] | ItemsPage<ShadowRun>>(`${this.base}/courses/${courseId}/shadow-runs`)
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<ShadowRun>).items ?? []));
  }

  startShadowRun(courseId: string, request: StartShadowRunRequest): Observable<ShadowRun> {
    return this.http.post<ShadowRun>(
      `${this.base}/courses/${courseId}/shadow-runs`,
      request
    );
  }

  /** Catálogo de proveedores instalados, con sus campos de credencial reales. */
  listProviders(): Observable<readonly ProviderDescriptor[]> {
    return this.http
      .get<readonly ProviderDescriptor[] | ItemsPage<ProviderDescriptor>>(`${this.base}/admin/providers`)
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<ProviderDescriptor>).items ?? []));
  }

  createProviderCredential(
    request: CreateProviderCredentialRequest
  ): Observable<ProviderCredentialSummary> {
    return this.http.post<ProviderCredentialSummary>(
      `${this.base}/admin/provider-credentials`,
      request
    );
  }

  /** Modelos reales disponibles para una credencial ya registrada. */
  discoverModels(credentialId: string): Observable<readonly DiscoveredModel[]> {
    return this.http
      .post<readonly DiscoveredModel[] | ItemsPage<DiscoveredModel>>(
        `${this.base}/admin/provider-credentials/${credentialId}/discover-models`,
        {}
      )
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<DiscoveredModel>).items ?? []));
  }

  /** Envía un mensaje fijo al modelo para comprobar que la credencial responde. */
  testModel(credentialId: string, modelId: string): Observable<TestModelResponse> {
    return this.http.post<TestModelResponse>(
      `${this.base}/admin/provider-credentials/${credentialId}/test-model`,
      { modelId }
    );
  }

  createModelDeployment(
    credentialId: string,
    request: CreateModelDeploymentRequest
  ): Observable<ModelDeployment> {
    return this.http.post<ModelDeployment>(
      `${this.base}/admin/provider-credentials/${credentialId}/deployments`,
      request
    );
  }
}
