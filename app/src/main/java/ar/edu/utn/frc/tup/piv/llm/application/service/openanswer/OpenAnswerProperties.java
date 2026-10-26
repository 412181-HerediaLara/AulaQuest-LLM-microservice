package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Configuración del corrector de preguntas abiertas (llm.open-answer.*).
// Los umbrales son provisorios hasta calibrarlos con respuestas reales.
/** @param trustedService servicio que puede pedir correcciones
 * @param requiredScope scope que tiene que traer su token
 * @param acceptCoverage cobertura por defecto desde la que se sugiere correcta
 * @param rejectCoverage cobertura por defecto debajo de la cual no hay cobertura
 * @param maxEditDistance tope de typos por defecto
 * @param maxFragmentTerms términos clave que aporta como máximo el material */
@ConfigurationProperties(prefix = "llm.open-answer")
public record OpenAnswerProperties(
    String trustedService,
    String requiredScope,
    double acceptCoverage,
    double rejectCoverage,
    int maxEditDistance,
    int maxFragmentTerms) {

  /** Umbrales por defecto del curso.
   * @return la tolerancia por defecto, ya validada */
  public CoverageTolerance defaultTolerance() {
    return new CoverageTolerance(acceptCoverage, rejectCoverage, maxEditDistance);
  }
}
