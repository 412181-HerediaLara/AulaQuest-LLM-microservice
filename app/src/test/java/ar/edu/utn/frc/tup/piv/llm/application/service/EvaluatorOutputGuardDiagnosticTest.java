package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import org.junit.jupiter.api.Test;

/** El log de un diferimiento dice que la respuesta llegó truncada, sin
 * conservar su contenido. */
class EvaluatorOutputGuardDiagnosticTest {

  @Test
  void aTruncatedResponseIsNamedInTheSafeDiagnostic() {
    assertThat(EvaluatorOutputGuard.safeDiagnostic(new TruncatedModelResponseException()))
        .isEqualTo(" [respuesta truncada por el tope de salida]");
    assertThat(EvaluatorOutputGuard.safeDiagnostic(new InvalidModelResponseException("contenido"))).isEmpty();
  }
}
