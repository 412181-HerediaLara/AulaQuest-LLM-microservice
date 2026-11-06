package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Origen del material indexado en el índice RAG (HU 4477 / Tema 02).
 * `FILE` es un documento ofimático (PDF, DOCX, PPTX, XLSX…) descargado por el
 * Gateway; `LINK` una URL externa raspada a profundidad 0; `VIDEO` la
 * transcripción de un video (subtítulos cerrados o el transcript de Cursos);
 * `REPOSITORY` un repositorio de GitHub (o un subdirectorio) con material
 * teórico. */
public enum SourceType {
  /** Documento ofimático descargado como binario. */
  FILE,
  /** Página web enlazada, con extracción del contenido principal. */
  LINK,
  /** Video cuya transcripción se obtiene de subtítulos cerrados o de Cursos. */
  VIDEO,
  /** Repositorio de GitHub con uno o más archivos de material teórico. */
  REPOSITORY,
  /** Material teórico editorial provisto inline en una sección de Cursos. */
  SECTION
}
