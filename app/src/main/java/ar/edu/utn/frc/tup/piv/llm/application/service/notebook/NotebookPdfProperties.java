package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Configuración técnica del resumen en PDF (SDD 22, D13): la bandera que lo apaga en todo el
 * servicio, la guarda técnica de hojas (también con la key propia) y el plazo de cada llamado. */
@Component
public class NotebookPdfProperties {
  /** Si el PDF existe en el servicio. */
  private final boolean enabled;
  /** Hojas máximas de cualquier PDF, aunque pague el alumno. */
  private final int technicalMaxPages;
  /** Plazo de cada llamado al modelo, en milisegundos. */
  private final long invocationTimeoutMs;

  /** @param enabledParam si el PDF existe en el servicio
   * @param technicalMaxPagesParam hojas máximas de cualquier PDF
   * @param invocationTimeoutMsParam plazo de cada llamado al modelo */
  public NotebookPdfProperties(@Value("${llm.agent.notebook.pdf.enabled:false}") boolean enabledParam,
      @Value("${llm.agent.notebook.pdf.technical-max-pages:100}") int technicalMaxPagesParam,
      @Value("${llm.agent.notebook.pdf.invocation-timeout-ms:60000}") long invocationTimeoutMsParam) {
    this.enabled = enabledParam;
    this.technicalMaxPages = technicalMaxPagesParam;
    this.invocationTimeoutMs = invocationTimeoutMsParam;
  }

  /** @return si el PDF existe en el servicio */
  public boolean enabled() {
    return enabled;
  }

  /** @return hojas máximas de cualquier PDF */
  public int technicalMaxPages() {
    return technicalMaxPages;
  }

  /** @return plazo de cada llamado al modelo, en milisegundos */
  public long invocationTimeoutMs() {
    return invocationTimeoutMs;
  }
}
