package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Ruta de extracción que aplica el indexador para una página clasificada.
 * Cada {@link PageType} mapea a exactamente una ruta (ver
 * {@link PageClassification#of(int, PageType)}). */
public enum ExtractionRoute {
  /** Texto plano de la capa de texto del PDF. */
  TEXT,
  /** Reconocimiento óptico de caracteres sobre la imagen de la página. */
  OCR,
  /** Extracción de tablas (p.ej. Tabula) y normalización a filas/columnas. */
  TABLE_EXTRACTION,
  /** Descripción visual del contenido vía AI Gateway (M1). */
  VISION
}
