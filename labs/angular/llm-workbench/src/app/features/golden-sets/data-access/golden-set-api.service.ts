import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { DATA_SOURCE_MODE, type DataSourceMode } from '../../../core/config/data-source.token';
import type {
  CourseGoldenSetView,
  CreateGoldenSetDraftRequest,
  CreateImportBatchRequest,
  EligibleInteraction,
  GoldenSetCaseInput,
  GoldenSetCaseSummary,
  GoldenSetDetail,
  ImportBatch,
  SyntheticCaseRequest,
  SyntheticProposalResponse
} from '../models/golden-set.models';

interface ItemsPage<T> {
  readonly items: readonly T[];
}

@Injectable({ providedIn: 'root' })
export class GoldenSetApiService {
  private readonly http = inject(HttpClient);
  readonly mode: DataSourceMode = inject(DATA_SOURCE_MODE, { optional: true }) ?? 'LIVE';
  private readonly base = environment.baseUrl;

  private coursePath(courseId: string): string {
    return `${this.base}/courses/${courseId}`;
  }

  listGoldenSets(courseId: string): Observable<readonly CourseGoldenSetView[]> {
    return this.http
      .get<ItemsPage<CourseGoldenSetView>>(`${this.coursePath(courseId)}/golden-sets`)
      .pipe(map((page) => page.items));
  }

  getGoldenSetDetail(courseId: string, versionId: string): Observable<GoldenSetDetail> {
    return this.http.get<GoldenSetDetail>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}`
    );
  }

  getGoldenSetDetailsBatch(
    courseId: string,
    versionIds: readonly string[]
  ): Observable<readonly GoldenSetDetail[]> {
    return this.http
      .post<ItemsPage<GoldenSetDetail>>(
        `${this.coursePath(courseId)}/golden-sets/details:batch`,
        { version_ids: versionIds }
      )
      .pipe(map((page) => page.items));
  }

  createDraft(courseId: string, request: CreateGoldenSetDraftRequest): Observable<CourseGoldenSetView> {
    return this.http.post<CourseGoldenSetView>(
      `${this.coursePath(courseId)}/golden-sets`,
      request
    );
  }

  copyFromBase(courseId: string, baseVersionId: string): Observable<CourseGoldenSetView> {
    return this.http.post<CourseGoldenSetView>(
      `${this.coursePath(courseId)}/golden-sets/copy-from-base/${baseVersionId}`,
      {}
    );
  }

  addCase(courseId: string, versionId: string, input: GoldenSetCaseInput): Observable<GoldenSetCaseSummary> {
    return this.http.post<GoldenSetCaseSummary>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}/cases`,
      toCaseRequest(input)
    );
  }

  updateCase(
    courseId: string,
    versionId: string,
    caseId: string,
    input: GoldenSetCaseInput
  ): Observable<GoldenSetCaseSummary> {
    return this.http.patch<GoldenSetCaseSummary>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}/cases/${caseId}`,
      toCaseRequest(input)
    );
  }

  publish(courseId: string, versionId: string): Observable<void> {
    return this.http.post<void>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}/publish`,
      {}
    );
  }

  createNextVersion(courseId: string, versionId: string): Observable<CourseGoldenSetView> {
    return this.http.post<CourseGoldenSetView>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}/next-version`,
      {}
    );
  }

  deleteDraft(courseId: string, versionId: string): Observable<void> {
    return this.http.delete<void>(
      `${this.coursePath(courseId)}/golden-sets/${versionId}`
    );
  }

  getEligibleInteractions(courseId: string): Observable<readonly EligibleInteraction[]> {
    return this.http
      .get<ItemsPage<EligibleInteraction>>(`${this.coursePath(courseId)}/eligible-interactions`)
      .pipe(map((page) => page.items ?? []));
  }

  /**
   * `SyntheticGoldenSetController` acepta `{ count }` y responde 202 Accepted
   * con una propuesta asíncrona (`SyntheticProposalResponse`), no un caso
   * individual listo para usar.
   */
  generateSyntheticCase(
    courseId: string,
    request: SyntheticCaseRequest
  ): Observable<SyntheticProposalResponse> {
    return this.http.post<SyntheticProposalResponse>(
      `${this.coursePath(courseId)}/synthetic-golden-set-cases`,
      request
    );
  }

  createImportBatch(
    courseId: string,
    request: CreateImportBatchRequest,
    idempotencyKey: string
  ): Observable<ImportBatch> {
    return this.http.post<ImportBatch>(
      `${this.coursePath(courseId)}/golden-set-imports`,
      request,
      { headers: { 'Idempotency-Key': idempotencyKey } }
    );
  }

  validateImportBatch(courseId: string, batchId: string): Observable<ImportBatch> {
    return this.http.post<ImportBatch>(
      `${this.coursePath(courseId)}/golden-set-imports/${batchId}/validate`,
      {}
    );
  }

  /** El controller confirma con `201 Created` sin cuerpo (`ResponseEntity<Void>`). */
  commitImportBatch(courseId: string, batchId: string): Observable<void> {
    return this.http.post<void>(
      `${this.coursePath(courseId)}/golden-set-imports/${batchId}/commit`,
      {}
    );
  }
}

function toCaseRequest(input: GoldenSetCaseInput): Omit<GoldenSetCaseInput, 'referenceFeedback'> & {
  readonly scoreJustifications?: Record<string, unknown>;
} {
  const { referenceFeedback, ...caseInput } = input;
  return {
    ...caseInput,
    ...(referenceFeedback === undefined ? {} : { scoreJustifications: referenceFeedback })
  };
}
