package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Optional;

/** Reconocimiento óptico de caracteres de una página escaneada (HU #3989,
 * tarea 3991). Aísla la librería concreta (Tess4J) detrás de un puerto. */
public interface OcrPort {
  /** @param pdfBytes contenido crudo del PDF
   * @param pageNumber página a reconocer, 1-based
   * @return el texto reconocido, o vacío si el OCR está apagado o no disponible */
  Optional<String> recognize(byte[] pdfBytes, int pageNumber);
}
