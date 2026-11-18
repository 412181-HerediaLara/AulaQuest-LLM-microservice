package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorSchemaViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorSchemaViolation.Violation;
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

  @Test
  void aSchemaViolationNamesTheBrokenRuleAndTheDimensionButNeverTheMessage() {
    var tooLong = new EvaluatorSchemaViolation(
        Violation.JUSTIFICATION_TOO_LONG, "claridad", "texto del modelo que no debe verse", null);
    var unsafeKey = new EvaluatorSchemaViolation(
        Violation.UNKNOWN_FIELD, "campo con texto libre", "otro texto", null);

    assertThat(EvaluatorOutputGuard.safeDiagnostic(tooLong))
        .isEqualTo(" [violation=JUSTIFICATION_TOO_LONG, dimension='claridad']");
    assertThat(EvaluatorOutputGuard.safeDiagnostic(unsafeKey)).isEqualTo(" [violation=UNKNOWN_FIELD]");
  }
}
