import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, forkJoin, map, of, switchMap } from 'rxjs';
import { Credential, Deployment, FakeProgram, GatewayCall } from './models';

@Injectable({providedIn: 'root'})
export class FailoverApiService {
  private readonly http = inject(HttpClient);
  private readonly admin = '/demo/admin/api/llm';
  private readonly tutor = '/demo/tutor/api/llm';

  ping(): Observable<boolean> { return this.http.get('/api/llm/public/ping', {responseType: 'text'}).pipe(map(() => true)); }
  fakeState(): Observable<unknown> { return this.http.get('/demo/control/control/state'); }
  resetFake(): Observable<unknown> { return this.http.post('/demo/control/control/reset', {}); }
  configureFake(programs: Record<string, FakeProgram>): Observable<unknown> { return this.http.put('/demo/control/control/scenario', {programs}); }
  calls(): Observable<GatewayCall[]> { return this.http.get<GatewayCall[]>(`${this.admin}/admin/gateway/calls?limit=100`); }
  usage(): Observable<unknown> { return this.http.get(`${this.admin}/admin/gateway/usage`); }
  tutorInteraction(): Observable<unknown> {
    const id = crypto.randomUUID();
    return this.http.post(`${this.tutor}/tutor/interactions`, {
      attempt_id: crypto.randomUUID(), challenge_id: crypto.randomUUID(), course_cohort_id: crypto.randomUUID(), learner_id: crypto.randomUUID(),
      message: '¿Cómo puedo razonar el caso base de una recursión?', risk_level: 'low'
    }, {headers: new HttpHeaders({'Idempotency-Key': id})});
  }
  evaluatorChat(deploymentId: string): Observable<unknown> { return this.http.post(`${this.admin}/admin/evaluator-models/${deploymentId}/chat`, {message: 'Prueba de disponibilidad del evaluador'}); }
  evaluatorDeployments(): Observable<Deployment[]> { return this.http.get<{items: Deployment[]}>(`${this.admin}/admin/evaluator-models`).pipe(map(page => page.items ?? [])); }
  bootstrap(): Observable<void> {
    return this.http.get<{items: Credential[]}>(`${this.admin}/admin/provider-credentials`).pipe(
      switchMap(result => this.http.get<{items: Deployment[]}>(`${this.admin}/admin/evaluator-models`).pipe(
        switchMap(existing => forkJoin(['demo-a', 'demo-b', 'demo-c'].map((key, index) => this.ensureCredential(result.items ?? [], key).pipe(switchMap(credential => this.ensureDeployment(credential, existing.items ?? [], key, index + 1))))),)
      )),
      switchMap(deployments => this.http.put(`${this.admin}/model-assignments/tutor/candidates`, {
        principal_model_deployment_id: deployments[0].id,
        backups: [{model_deployment_id: deployments[1].id, priority: 1}, {model_deployment_id: deployments[2].id, priority: 2}]
      }, {headers: new HttpHeaders({'Idempotency-Key': crypto.randomUUID()})})),
      map(() => undefined)
    );
  }
  private ensureCredential(existing: Credential[], key: string): Observable<Credential> {
    const found = existing.find(item => (item.provider_key ?? item.providerKey) === key && item.state === 'ACTIVE');
    return found ? of(found) : this.http.post<Credential>(`${this.admin}/admin/provider-credentials`, {
      provider_key: key, display_name: `AI Gateway failover demo ${key.toUpperCase()}`,
      configuration: {baseUrl: 'http://127.0.0.1:9090'}, secrets: {apiKey: `local-${key}`}
    });
  }
  private ensureDeployment(credential: Credential, deployments: Deployment[], key: string, slot: number): Observable<Deployment> {
    const id = credential.id ?? credential.identity?.id;
    if (!id) { throw new Error(`La credencial ${key} no devolvió id`); }
    const existing = deployments.find(item => (item.credential_id ?? item.credentialId) === id && (item.model_id ?? item.modelId) === key);
    if (existing) { return of(existing); }
    return this.http.post<Deployment>(`${this.admin}/admin/provider-credentials/${id}/deployments`, {model_id: key, slot});
  }
}
