import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { DATA_SOURCE_MODE, type DataSourceMode } from '../../../core/config/data-source.token';
import type {
  CreateRubricDraftRequest,
  RubricSummary,
  RubricTemplateSummary,
  RubricVersion,
  UpdateRubricDimensionsRequest
} from '../models/rubric.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

@Injectable({ providedIn: 'root' })
export class RubricApiService {
  private readonly http = inject(HttpClient);
  readonly mode: DataSourceMode = inject(DATA_SOURCE_MODE, { optional: true }) ?? 'LIVE';
  private readonly base = environment.baseUrl;

  private coursePath(courseId: string): string {
    return `${this.base}/courses/${courseId}`;
  }

  listRubrics(courseId: string): Observable<readonly RubricSummary[]> {
    return this.http
      .get<ItemsPage<RubricSummary>>(`${this.coursePath(courseId)}/rubrics`)
      .pipe(map((page) => page.items));
  }

  getRubricDetail(courseId: string, versionId: string): Observable<RubricVersion> {
    return this.http.get<RubricVersion>(
      `${this.coursePath(courseId)}/rubrics/${versionId}`
    );
  }

  listTemplates(): Observable<readonly RubricTemplateSummary[]> {
    return this.http
      .get<readonly RubricTemplateSummary[] | ItemsPage<RubricTemplateSummary>>(`${this.base}/rubric-templates`)
      .pipe(map((res) => Array.isArray(res) ? res : (res as ItemsPage<RubricTemplateSummary>).items ?? []));
  }

  createDraft(courseId: string, request: CreateRubricDraftRequest): Observable<RubricVersion> {
    return this.http.post<RubricVersion>(
      `${this.coursePath(courseId)}/rubrics`,
      request
    );
  }

  updateDimensions(
    courseId: string,
    versionId: string,
    revision: number,
    request: UpdateRubricDimensionsRequest
  ): Observable<RubricVersion> {
    return this.http.patch<RubricVersion>(
      `${this.coursePath(courseId)}/rubrics/${versionId}`,
      request,
      { headers: { 'If-Match': String(revision) } }
    );
  }

  publish(courseId: string, versionId: string): Observable<void> {
    return this.http.post<void>(
      `${this.coursePath(courseId)}/rubrics/${versionId}/publish`,
      {}
    );
  }

  createNextVersion(courseId: string, versionId: string): Observable<RubricVersion> {
    return this.http.post<RubricVersion>(
      `${this.coursePath(courseId)}/rubrics/${versionId}/next-version`,
      {}
    );
  }
}
