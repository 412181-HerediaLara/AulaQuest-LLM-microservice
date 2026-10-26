import { HttpClient, HttpErrorResponse, HttpHeaders, HttpResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Observable, catchError, map, switchMap, throwError } from 'rxjs';
import {
  DraftView,
  EvaluatorModelDeploymentItem,
  GenerationRequestPayload,
  GenerationRequestStatusView,
  GenerationRequestSummary,
  ModelAssignmentResponse,
  ProblemDetail,
  ProviderCredentialItem,
  QuestionEditionPayload,
  QuestionReviewStatus,
} from '../models/generator.models';

/**
 * Cliente HTTP tipado para interactuar con el API Gateway de llm-service (EP-11).
 * Implementa todos los contratos de solicitud, seguimiento, borrador, edición y aprobación.
 * Transforma respuestas de error en instancias estructuradas de ProblemDetail (RFC 7807).
 */
@Injectable({ providedIn: 'root' })
export class GeneratorService {
  private readonly http = inject(HttpClient);

  /** Identificador del recurso actualmente en mutación (para spinners de progreso). */
  readonly mutatingId = signal<string | null>(null);

  private static readonly API_BASE = '/api/llm';
  private static readonly ADMIN_PREFIX = '/demo/admin';
  private static readonly GEN_PREFIX = '/demo/generador';

  /**
   * Verifica la conectividad con llm-service (/api/llm/public/ping).
   */
  ping(): Observable<boolean> {
    return this.http
      .get(`${GeneratorService.API_BASE}/public/ping`, { responseType: 'text' })
      .pipe(
        map(() => true),
        catchError(() => throwError(() => false)),
      );
  }

  /**
   * Consulta si la función generator tiene actualmente asignado un modelo.
   */
  checkModelAssignment(): Observable<boolean> {
    return this.http
      .get<ModelAssignmentResponse>(
        `${GeneratorService.ADMIN_PREFIX}${GeneratorService.API_BASE}/model-assignments/generator`,
      )
      .pipe(
        map(res => !!res && !!res.model_deployment_id),
        catchError(() => throwError(() => false)),
      );
  }

  /**
   * Realiza el aprovisionamiento de fake-generator para la función generator:
   * 1. Verifica o crea la credencial fake (admin-service con scope llm.golden-set.manage).
   * 2. Registra el despliegue fake-generator si aún no existe.
   * 3. Asigna el despliegue a la función generator con PUT idempotente.
   */
  setupFakeGenerator(): Observable<string> {
    const adminUrl = `${GeneratorService.ADMIN_PREFIX}${GeneratorService.API_BASE}`;
    const idKey = crypto.randomUUID();

    // 1. Obtiene o crea credencial
    return this.http.get<{ items: ProviderCredentialItem[] }>(`${adminUrl}/admin/provider-credentials`).pipe(
      switchMap(creds => {
        const fake = (creds.items || []).find(c => c.provider_key === 'fake' && c.state === 'ACTIVE');
        if (fake) {
          return this.setupDeploymentAndAssignment(adminUrl, fake.id, idKey);
        }

        return this.http
          .post<ProviderCredentialItem>(`${adminUrl}/admin/provider-credentials`, {
            provider_key: 'fake',
            display_name: 'Fake generador (demo)',
          })
          .pipe(
            switchMap(created => this.setupDeploymentAndAssignment(adminUrl, created.id, idKey)),
          );
      }),
      // Los HttpErrorResponse se normalizan; un ProblemDetail propio (sin slot libre) pasa tal cual.
      catchError(err => (err instanceof HttpErrorResponse ? this.handleError(err) : throwError(() => err))),
    );
  }

  private setupDeploymentAndAssignment(adminUrl: string, credId: string, idKey: string): Observable<string> {
    return this.http.get<{ items: EvaluatorModelDeploymentItem[] }>(`${adminUrl}/admin/evaluator-models`).pipe(
      switchMap(deps => {
        const items = deps.items || [];
        const existing = items.find(d => d.model_id === 'fake-generator');
        if (existing) {
          return this.assignModel(adminUrl, existing.id, idKey);
        }

        const usedSlots = items.map(d => d.candidate_slot).filter((s): s is number => s != null);
        const freeSlot = [1, 2, 3].find(s => !usedSlots.includes(s));
        if (freeSlot === undefined) {
          const noSlot: ProblemDetail = {
            status: 409,
            title: 'Sin slot de candidato libre',
            detail: 'No hay slot de candidato libre (1–3) para registrar fake-generator.',
          };
          return throwError(() => noSlot);
        }

        return this.http
          .post<EvaluatorModelDeploymentItem>(`${adminUrl}/admin/provider-credentials/${credId}/deployments`, {
            model_id: 'fake-generator',
            slot: freeSlot,
          })
          .pipe(switchMap(dep => this.assignModel(adminUrl, dep.id, idKey)));
      }),
    );
  }

  private assignModel(adminUrl: string, depId: string, idKey: string): Observable<string> {
    const headers = new HttpHeaders({ 'Idempotency-Key': idKey });
    return this.http
      .put<ModelAssignmentResponse>(
        `${adminUrl}/model-assignments/generator`,
        { model_deployment_id: depId },
        { headers },
      )
      .pipe(map(() => depId));
  }

  /**
   * Pide una nueva generación de evaluación teórica (asíncrona).
   * Devuelve el objeto del pedido aceptado con su identificador.
   */
  createGenerationRequest(
    cohortId: string,
    payload: GenerationRequestPayload,
  ): Observable<GenerationRequestStatusView> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests`;
    const headers = new HttpHeaders({ 'Idempotency-Key': crypto.randomUUID() });

    return this.http.post<GenerationRequestStatusView>(url, payload, { headers }).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Lista los pedidos previos del docente en la cohorte.
   */
  listGenerationRequests(cohortId: string): Observable<GenerationRequestSummary[]> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests`;
    return this.http.get<{ items: GenerationRequestSummary[] } | GenerationRequestSummary[]>(url).pipe(
      map(res => (Array.isArray(res) ? res : res.items || [])),
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Consulta el estado actual de un pedido (sondeo/polling).
   */
  getGenerationRequestStatus(cohortId: string, requestId: string): Observable<GenerationRequestStatusView> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}`;
    return this.http.get<GenerationRequestStatusView>(url).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Carga el borrador generado de preguntas para revisión humana.
   * Responde 409 si el pedido aún no está READY.
   */
  getDraft(cohortId: string, requestId: string, version?: number): Observable<DraftView> {
    const query = version ? `?version=${version}` : '';
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft${query}`;
    return this.http.get<DraftView>(url).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Guarda las modificaciones de enunciado u opciones/respuestas de una pregunta.
   */
  saveQuestionEdition(
    cohortId: string,
    requestId: string,
    questionId: string,
    payload: QuestionEditionPayload,
  ): Observable<void> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft/questions/${questionId}`;
    return this.http.patch<void>(url, payload).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Actualiza el estado de revisión de una pregunta (APPROVED, DISCARDED, PENDING).
   */
  updateReviewStatus(
    cohortId: string,
    requestId: string,
    questionId: string,
    reviewStatus: QuestionReviewStatus,
  ): Observable<void> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft/questions/${questionId}/review`;
    return this.http.put<void>(url, { review_status: reviewStatus }).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Regenera una pregunta fallida o insatisfactoria contra el modelo.
   */
  regenerateQuestion(cohortId: string, requestId: string, questionId: string): Observable<void> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft/questions/${questionId}/regeneration`;
    return this.http.post<void>(url, null).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Aprueba formalmente el conjunto de preguntas (hace inmutable la versión).
   */
  approveSet(
    cohortId: string,
    requestId: string,
    acknowledgeRetiredSources: boolean,
  ): Observable<void> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft/approval`;
    return this.http.post<void>(url, { acknowledge_retired_sources: acknowledgeRetiredSources }).pipe(
      catchError(err => this.handleError(err)),
    );
  }

  /**
   * Abre una nueva versión editable a partir de un borrador ya aprobado.
   */
  createNewVersion(
    cohortId: string,
    requestId: string,
  ): Observable<{ nextVersion: number; location: string | null }> {
    const url = `${GeneratorService.GEN_PREFIX}${GeneratorService.API_BASE}/v1/courses/${cohortId}/generation-requests/${requestId}/draft/versions`;
    return this.http.post(url, null, { observe: 'response', responseType: 'text' }).pipe(
      map((res: HttpResponse<string>) => {
        const location = res.headers.get('Location');
        const match = location ? location.match(/version=(\d+)/) : null;
        const nextVersion = match ? Number(match[1]) : 2;
        return { nextVersion, location };
      }),
      catchError(err => this.handleError(err)),
    );
  }

  /** Formatea un ProblemDetail en un string legible. */
  static formatProblem(problem: ProblemDetail | undefined): string {
    if (!problem) return 'Ocurrió un error inesperado';
    const base = problem.detail || problem.title || problem.error || 'Error en la operación';
    const extras: string[] = [];
    if (problem.violations?.length) extras.push(`violations: ${problem.violations.join(' · ')}`);
    if (problem.pending_question_ids?.length) {
      extras.push(`pendientes: ${problem.pending_question_ids.join(', ')}`);
    }
    if (problem.retry_after != null) extras.push(`retry_after: ${problem.retry_after}s`);
    return extras.length > 0 ? `${base} (${extras.join('; ')})` : base;
  }

  private handleError(error: HttpErrorResponse): Observable<never> {
    let pd: ProblemDetail;
    if (error.error && typeof error.error === 'object') {
      pd = error.error as ProblemDetail;
      if (!pd.status) pd.status = error.status;
    } else {
      pd = {
        status: error.status,
        title: error.statusText || 'Error de comunicación',
        detail: typeof error.error === 'string' ? error.error : error.message,
      };
    }
    return throwError(() => pd);
  }
}
