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
  last_error: string | null;
  created_at: string | null;
  updated_at: string | null;
  document_id: string | null;
}

/** Documento RAG listado por GET /rag/documents. */
export interface RagDocumentView {
  id: string;
  course_cohort_id: string;
  filename: string;
  source_type: RagSourceType | null;
  active: boolean;
  version: number;
  page_count: number;
  chunk_count: number;
  pending_reindex_chunks: number;
  created_at: string;
  file_size_bytes: number;
  preview_text: string;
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
  evaluated_at: string | null;
}

/** Detalle de error RFC 7807 (application/problem+json). */
export interface ProblemDetail {
  title?: string;
  status?: number;
  detail?: string;
  error?: string;
  request_id?: string;
}
