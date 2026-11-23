package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import java.time.LocalDate;

/** Maqueta el PDF de un resumen del cuaderno (SDD 22, D8). */
public interface SummaryPdfRendererPort {

  /** El PDF armado.
   * @param bytes el archivo
   * @param pages cuántas hojas tiene */
  record Rendered(byte[] bytes, int pages) { }

  /** @param content título, secciones y fuentes
   * @param config tamaño, letra, portada, índice y lista de fuentes
   * @param date fecha que va en la portada
   * @return el PDF y sus hojas */
  Rendered render(PdfContent content, PdfConfig config, LocalDate date);
}
