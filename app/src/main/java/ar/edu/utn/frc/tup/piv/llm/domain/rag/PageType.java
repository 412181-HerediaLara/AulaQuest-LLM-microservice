package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Tipo de contenido dominante de una página del material, según la
 * clasificación de la HU #3989. Vocabulario único compartido por la
 * clasificación, la ruta de extracción y la futura persistencia. */
public enum PageType {
  /** Página con capa de texto extraíble: se indexa con el texto plano. */
  TEXT,
  /** Página escaneada (imagen con texto, sin capa de texto): requiere OCR. */
  SCANNED_TEXT,
  /** Página con tabla detectada: requiere extracción tabular. */
  TABLE,
  /** Figura/gráfico visual: requiere descripción multimodal (visión). */
  FIGURE,
  /** Diagrama detectado: requiere descripción multimodal (visión). */
  DIAGRAM
}
