import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import type { CourseGoldenSetView } from '../../golden-sets/models/golden-set.models';
import type { RubricPackInput, RubricPackVersion } from '../models/rubric-pack.models';

interface ItemsPage<T> { readonly items: readonly T[]; }

@Injectable({ providedIn: 'root' })
export class RubricPackApiService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.baseUrl;

  list(courseId: string): Observable<readonly RubricPackVersion[]> {
    return this.http.get<ItemsPage<RubricPackVersion>>(`${this.path(courseId)}/rubric-packs`)
      .pipe(map((page) => page.items));
  }

  get(courseId: string, versionId: string): Observable<RubricPackVersion> {
    return this.http.get<RubricPackVersion>(`${this.path(courseId)}/rubric-packs/${versionId}`);
  }

  create(courseId: string, input: RubricPackInput): Observable<RubricPackVersion> {
    return this.http.post<RubricPackVersion>(`${this.path(courseId)}/rubric-packs`, input);
  }

  update(courseId: string, versionId: string, revision: number, input: RubricPackInput): Observable<RubricPackVersion> {
    return this.http.patch<RubricPackVersion>(`${this.path(courseId)}/rubric-packs/${versionId}`, input,
      { headers: { 'If-Match': String(revision) } });
  }

  publish(courseId: string, versionId: string, goldenSetVersionId: string): Observable<RubricPackVersion> {
    return this.http.post<RubricPackVersion>(`${this.path(courseId)}/rubric-packs/${versionId}/publish`, {
      golden_set_version_id: goldenSetVersionId
    });
  }

  deriveGoldenSet(courseId: string, versionId: string, goldenSetVersionId: string): Observable<CourseGoldenSetView> {
    return this.http.post<CourseGoldenSetView>(
      `${this.path(courseId)}/rubric-packs/${versionId}/derive-golden-set`, {
        golden_set_version_id: goldenSetVersionId
      });
  }

  nextVersion(courseId: string, versionId: string): Observable<RubricPackVersion> {
    return this.http.post<RubricPackVersion>(`${this.path(courseId)}/rubric-packs/${versionId}/next-version`, {});
  }

  retire(courseId: string, versionId: string): Observable<void> {
    return this.http.delete<void>(`${this.path(courseId)}/rubric-packs/${versionId}`);
  }

  private path(courseId: string): string { return `${this.base}/courses/${courseId}`; }
}
