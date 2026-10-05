import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { Observable, catchError, finalize, throwError } from 'rxjs';
import {
  ProblemDetail,
  RagDocumentView,
  RagIngestionJobView,
  RagQualityReport,
} from '../models/rag-dashboard.models';

/**
 * Cliente HTTP de la interfaz docente del RAG (HU #4008).
 * Única frontera con `/api/llm/v1/rag/**`: los componentes no llaman al
 * backend por su cuenta.
 */
@Injectable({ providedIn: 'root' })
export class RagDashboardService {
  private readonly http = inject(HttpClient);

  /** Id del recurso con una mutación en curso (activar / reintentar). */
  readonly mutating = signal<string | null>(null);

  private static readonly BASE = '/api/llm/v1/rag';

  /** @param courseCohortId cohorte a consultar */
  listDocuments(courseCohortId: string): Observable<RagDocumentView[]> {
    const params = new HttpParams().set('course_cohort_id', courseCohortId);
    return this.http.get<RagDocumentView[]>(`${RagDashboardService.BASE}/documents`, { params });
  }

  /** @param courseCohortId cohorte a consultar */
  listJobs(courseCohortId: string): Observable<RagIngestionJobView[]> {
    const params = new HttpParams().set('course_cohort_id', courseCohortId);
    return this.http.get<RagIngestionJobView[]>(`${RagDashboardService.BASE}/jobs`, { params });
  }

  /** @param documentId documento a inspeccionar */
  getQualityReport(documentId: string): Observable<RagQualityReport> {
    return this.http.get<RagQualityReport>(
      `${RagDashboardService.BASE}/documents/${documentId}/quality-report`,
    );
  }

  /** Activa una versión del material para la cohorte (Shadow Indexing). */
  activate(documentId: string): Observable<RagDocumentView> {
    return this.mutate(
      documentId,
      this.http.post<RagDocumentView>(
        `${RagDashboardService.BASE}/documents/${documentId}/activate`,
        null,
      ),
    );
  }

  /** Reintenta un trabajo de ingesta en estado FAILED. */
  retryJob(jobId: string): Observable<RagIngestionJobView> {
    return this.mutate(
      jobId,
      this.http.post<RagIngestionJobView>(
        `${RagDashboardService.BASE}/jobs/${jobId}/retry`,
        null,
      ),
    );
  }

  /** @param detail detalle RFC 7807 de una respuesta de error */
  static describeError(detail: ProblemDetail | undefined): string {
    return detail?.detail ?? detail?.title ?? 'Ocurrió un error inesperado';
  }

  private mutate<T>(key: string, request: Observable<T>): Observable<T> {
    this.mutating.set(key);
    return request.pipe(
      catchError((error: HttpErrorResponse) => {
        return throwError(() => ({ problem: (error.error as ProblemDetail) ?? {} }));
      }),
      finalize(() => this.mutating.set(null)),
    );
  }
}
