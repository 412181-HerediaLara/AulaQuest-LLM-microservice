package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Camino con IA del corrector (llm.open-answer.ai.*), apagado por defecto.
// Los umbrales son provisorios hasta calibrarlos con respuestas reales (H02 T2).
/** @param enabled si el camino con IA está encendido
 * @param acceptSimilarity similitud desde la que se acepta sin el juez
 * @param rejectSimilarity similitud debajo de la cual se rechaza sin el juez
 * @param judgeMinConfidence confianza mínima del juez para decidir solo
 * @param timeout espera máxima de cada llamada al Gateway
 * @param courseBudget corte por bolsa agotada del curso (L7); sin dato, apagado */
@ConfigurationProperties(prefix = "llm.open-answer.ai")
public record OpenAnswerAiProperties(
    boolean enabled,
    double acceptSimilarity,
    double rejectSimilarity,
    double judgeMinConfidence,
    Duration timeout,
    CourseBudget courseBudget) {

  /** @return si el corrector corta con la bolsa del curso agotada */
  public boolean courseBudgetEnabled() {
    return courseBudget != null && courseBudget.enabled();
  }

  // Interruptor propio del corrector, independiente del corte del evaluador.
  /** @param enabled si el corrector corta con la bolsa del curso agotada */
  public record CourseBudget(boolean enabled) { }
}
