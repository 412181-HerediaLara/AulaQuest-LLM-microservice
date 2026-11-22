package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// Claves bajo llm.evaluation.review: release-batch, release-backoff-base,
// release-backoff-max, release-max-failures y overdue-grace.
/** Configuración de la liberación de las notas retenidas vencidas.
 * @param batchSize dudas que se listan por vez
 * @param backoffBase primera espera tras una falla
 * @param backoffMax espera máxima entre reintentos
 * @param maxFailures fallas seguidas que piden alarma
 * @param overdueGrace cuánto puede estar vencida una nota sin alarmar */
@Component
public record ReleaseSettings(
    @Value("${llm.evaluation.review.release-batch:50}") int batchSize,
    @Value("${llm.evaluation.review.release-backoff-base:PT1M}") Duration backoffBase,
    @Value("${llm.evaluation.review.release-backoff-max:PT15M}") Duration backoffMax,
    @Value("${llm.evaluation.review.release-max-failures:5}") int maxFailures,
    @Value("${llm.evaluation.review.overdue-grace:PT5M}") Duration overdueGrace) {

  /** Valida la configuración al arrancar. */
  public ReleaseSettings {
    if (batchSize < 1 || maxFailures < 1 || overdueGrace.isNegative()) {
      throw new IllegalArgumentException("Liberación de notas retenidas: configuración inválida");
    }
    if (backoffBase.isNegative() || backoffBase.isZero() || backoffMax.compareTo(backoffBase) < 0) {
      throw new IllegalArgumentException("El backoff necesita 0 < base <= máximo");
    }
  }
}
