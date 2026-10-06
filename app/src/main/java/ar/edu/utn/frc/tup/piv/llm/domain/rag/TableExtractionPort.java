package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Extracción de tablas de un PDF (HU #3989, tarea 3993). Aísla la librería
 * concreta (Tabula) detrás de un puerto, como el resto de la ingesta. */
public interface TableExtractionPort {
  /** @param pdfBytes contenido crudo del PDF
   * @return las tablas detectadas, vacío si no hay o el PDF no es legible */
  List<ExtractedTable> extract(byte[] pdfBytes);
}
