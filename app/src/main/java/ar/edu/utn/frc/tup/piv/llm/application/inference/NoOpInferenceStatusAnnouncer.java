package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceStatusAnnouncer;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Aviso que no hace nada: rige con los eventos apagados (por defecto), así
 * el llamador sigue consultando por HTTP como siempre. */
@Component
@PracticalInferenceEnabled
@ConditionalOnProperty(prefix = "llm.inference.practical.events", name = "enabled",
    havingValue = "false", matchIfMissing = true)
public class NoOpInferenceStatusAnnouncer implements InferenceStatusAnnouncer {
  /** Sin dependencias: no hace nada. */
  NoOpInferenceStatusAnnouncer() {
    // Sin estado que inicializar.
  }

  /** {@inheritDoc} */
  @Override
  public void announce(InferenceOperation terminal, String externalReference) {
    // Eventos apagados: no se encola nada.
  }
}
