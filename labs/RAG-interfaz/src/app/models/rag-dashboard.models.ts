// Modelos de contrato de la interfaz docente del RAG (HU #4008).
// Espejan los DTO snake_case de llm-service (docs/contracts/llm-service.openapi.yaml).

/** Estado del ciclo de vida de un trabajo de ingesta. */
export type RagJobState = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'DEAD_LETTER';

/** Tipo de origen del material indexado. */
export type RagSourceType = 'FILE' | 'LINK' | 'VIDEO';

/** Trabajo de ingesta asíncrona devuelto por GET /rag/jobs. */
export interface RagIngestionJobView {
  id: string;
  course_cohort_id: string;
  content_id: string;
  source_type: RagSourceType;
  version: number;
  state: RagJobState;
  attempts: number;
  document_id: string | null;
  last_error: string | null;
}

/** Documento RAG listado por GET /rag/documents. */
export interface RagDocumentView {
  id: string;
  course_cohort_id: string;
  uploaded_at: string;
  file_name: string;
  file_size_bytes: number;
  page_count: number;
  chunk_count: number;
  preview_text: string;
  active: boolean;
  pending_chunks: number;
}

/** Reporte de calidad devuelto por GET /rag/documents/{id}/quality-report. */
export interface RagQualityReport {
  document_id: string;
  course_cohort_id: string;
  content_id: string | null;
  version: number;
  pages: number;
  chars_per_page_avg: number;
  non_printable_ratio: number;
  pages_without_text: number;
  threshold_value: number;
  passed: boolean;
}

/** Detalle de error RFC 7807 (application/problem+json). */
export interface ProblemDetail {
  title?: string;
  status?: number;
  detail?: string;
  error?: string;
  request_id?: string;
}
