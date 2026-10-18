import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { DATA_SOURCE_MODE, type DataSourceMode } from '../../../core/config/data-source.token';
import { SUPPRESS_PROBLEM_BANNER } from '../../../core/http/problem-detail.interceptor';
import type {
  AttachSkillVersionsRequest,
  CloneSkillLegacyRequest,
  CloneSkillVersionRequest,
  ContextBudgetEstimate,
  CourseSkillAttachment,
  CreateSkillRequest,
  CreateSkillVersionRequest,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion,
  SkillTransitionRequest,
  UpdateSkillMetadataRequest
} from '../models/skill.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

/**
 * Adaptador HTTP del tab Skills.
 *
 * Rutas y payloads alineados con `VersionedSkillsController` y
 * `EvaluatorSkillsController` (`docs/contracts/llm-service.openapi.yaml`):
 * `/evaluator-skills`, `/evaluator-skill-versions/{id}`, `/courses/{id}/evaluator-skills`
 * y `/evaluator-skill-context/estimate`.
 */
@Injectable({ providedIn: 'root' })
export class EvaluatorSkillApiService {
  private readonly http = inject(HttpClient);
  readonly mode: DataSourceMode = inject(DATA_SOURCE_MODE, { optional: true }) ?? 'LIVE';
  private readonly base = environment.baseUrl;

  getCatalog(tag?: string): Observable<readonly EvaluatorSkillSummary[]> {
    const url = tag ? `${this.base}/evaluator-skills?tag=${encodeURIComponent(tag)}` : `${this.base}/evaluator-skills`;
    return this.http
      .get<readonly EvaluatorSkillSummary[] | ItemsPage<EvaluatorSkillSummary>>(url)
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<EvaluatorSkillSummary>).items ?? []));
  }

  /**
   * Versiones de una skill. Con `quiet` un 4xx no abre el banner global: sirve para consultas que se
   * hacen por adelantado y donde una skill que el usuario no puede ver simplemente no se ofrece.
   */
  getSkillVersions(skillKey: string, quiet = false): Observable<readonly EvaluatorSkillVersion[]> {
    return this.http
      .get<readonly EvaluatorSkillVersion[] | ItemsPage<EvaluatorSkillVersion>>(
        `${this.base}/evaluator-skills/${encodeURIComponent(skillKey)}/versions`,
        quiet ? { context: new HttpContext().set(SUPPRESS_PROBLEM_BANNER, true) } : {}
      )
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<EvaluatorSkillVersion>).items ?? []));
  }

  getSkillVersionContent(skillVersionId: string): Observable<EvaluatorSkillVersion> {
    return this.http.get<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skill-versions/${skillVersionId}/content`
    );
  }

  createSkill(request: CreateSkillRequest): Observable<EvaluatorSkillVersion> {
    return this.http.post<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skills`,
      request
    );
  }

  createSkillVersion(skillKey: string, request: CreateSkillVersionRequest): Observable<EvaluatorSkillVersion> {
    return this.http.post<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skills/${encodeURIComponent(skillKey)}/versions`,
      request
    );
  }

  transitionVersion(skillVersionId: string, request: SkillTransitionRequest): Observable<EvaluatorSkillVersion> {
    return this.http.post<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skill-versions/${skillVersionId}/transitions`,
      request
    );
  }

  /** Edita metadata (nombre/descripción/visibilidad) sin crear una nueva versión. */
  updateMetadata(
    skillKey: string,
    request: UpdateSkillMetadataRequest,
    ifMatch?: string
  ): Observable<EvaluatorSkillVersion> {
    return this.http.patch<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skills/${encodeURIComponent(skillKey)}`,
      request,
      ifMatch ? { headers: { 'If-Match': ifMatch } } : {}
    );
  }

  /** Clona una versión pública a una skill privada e independiente (contrato versionado). */
  cloneVersion(skillVersionId: string, request: CloneSkillVersionRequest): Observable<EvaluatorSkillVersion> {
    return this.http.post<EvaluatorSkillVersion>(
      `${this.base}/evaluator-skill-versions/${skillVersionId}/clones`,
      request
    );
  }

  /** Clonado legacy por clave (contrato previo al versionado). */
  cloneLegacy(skillKey: string, request: CloneSkillLegacyRequest): Observable<unknown> {
    return this.http.post(
      `${this.base}/evaluator-skills/${encodeURIComponent(skillKey)}/clones`,
      request
    );
  }

  /** Adjunta versiones exactas de skill a un curso/desafío (distinto de `updateCourseSkills` por clave). */
  attachVersions(
    courseId: string,
    request: AttachSkillVersionsRequest
  ): Observable<readonly EvaluatorSkillVersion[]> {
    return this.http.post<readonly EvaluatorSkillVersion[]>(
      `${this.base}/courses/${courseId}/evaluator-skill-attachments`,
      request
    );
  }

  getCourseSkills(courseId: string): Observable<readonly CourseSkillAttachment[]> {
    return this.http
      .get<readonly CourseSkillAttachment[] | ItemsPage<CourseSkillAttachment>>(
        `${this.base}/courses/${courseId}/evaluator-skills`
      )
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<CourseSkillAttachment>).items ?? []));
  }

  updateCourseSkills(courseId: string, activeSkillKeys: readonly string[]): Observable<void> {
    return this.http.put<void>(
      `${this.base}/courses/${courseId}/evaluator-skills`,
      { activeSkillKeys }
    );
  }

  estimateContext(model: string, components: Readonly<Record<string, string>>): Observable<ContextBudgetEstimate> {
    return this.http.post<ContextBudgetEstimate>(
      `${this.base}/evaluator-skill-context/estimate?model=${encodeURIComponent(model)}`,
      components
    );
  }

  setFavorite(skillKey: string, favorite: boolean): Observable<void> {
    const url = `${this.base}/evaluator-skills/${encodeURIComponent(skillKey)}/favorite`;
    return favorite ? this.http.put<void>(url, {}) : this.http.delete<void>(url);
  }
}
