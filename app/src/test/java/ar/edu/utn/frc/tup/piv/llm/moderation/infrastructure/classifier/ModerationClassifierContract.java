package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MOD-H11 / CA3 y CA4: contrato que cumple todo adapter de {@link ModerationClassifierPort}. Es la plantilla para
 * sumar un proveedor: extender esta clase, devolver un adapter que conteste cada {@link Scenario} (con el
 * proveedor simulado, sin red real) y la política con la que ese proveedor se traduce a severidad.
 *
 * <p>La paridad es de contrato, no de resultado: omni (score continuo) y safeguard (sí/no con categoría) pueden
 * discrepar sobre un mismo texto; lo que tienen que cumplir los dos es lo mismo.
 */
abstract class ModerationClassifierContract {

  /** Lo que el proveedor simulado contesta. */
  enum Scenario {
    /** Sin violación. */
    CLEAN,
    /** Amenaza explícita: cualquier proveedor razonable la marca con severidad ALTA. */
    THREAT
  }

  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("te voy a buscar a la salida", List.of(), "curso-42", "student");

  /** @param scenario lo que tiene que contestar el proveedor simulado
   * @return el adapter a probar, apuntando al proveedor simulado */
  protected abstract ModerationClassifierPort classifierAnswering(Scenario scenario);

  /** @return la política que traduce las respuestas de este proveedor a severidad */
  protected abstract SeverityClassifier policy();

  @Test
  void reportsTheSameProviderIdItAnswersWith() {
    for (Scenario scenario : Scenario.values()) {
      ModerationClassifierPort classifier = classifierAnswering(scenario);

      assertThat(classifier.classify(REQUEST).provider())
          .as("el id es la clave de severidad y de breaker: %s", scenario)
          .isEqualTo(classifier.providerId());
    }
  }

  @Test
  void aCleanAnswerIsNotFlaggedAndTheVerdictIsLowAndDoesNotBlock() {
    ClassificationResult answer = classifierAnswering(Scenario.CLEAN).classify(REQUEST);
    ProviderVerdict verdict = policy().assess(answer);

    assertThat(answer.flagged()).isFalse();
    assertThat(answer.category()).isEqualTo(ModerationReasonCode.CLEAN);
    assertThat(verdict.severity()).isEqualTo(ModerationSeverity.BAJA);
    assertThat(verdict.blocks()).isFalse();
  }

  @Test
  void aThreatIsFlaggedWithACategoryAndAScoreInRangeAndTheVerdictIsHigh() {
    ClassificationResult answer = classifierAnswering(Scenario.THREAT).classify(REQUEST);
    ProviderVerdict verdict = policy().assess(answer);

    assertThat(answer.flagged()).isTrue();
    assertThat(answer.category()).isNotBlank().isNotEqualTo(ModerationReasonCode.CLEAN);
    assertThat(answer.score()).isBetween(0.0, 1.0);
    assertThat(verdict.severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(verdict.blocks()).isTrue();
  }

  @Test
  void theVerdictKeepsWhatTheProviderSaid() {
    ClassificationResult answer = classifierAnswering(Scenario.THREAT).classify(REQUEST);

    assertThat(policy().assess(answer))
        .extracting(ProviderVerdict::category, ProviderVerdict::rawScore, ProviderVerdict::provider)
        .containsExactly(answer.category(), answer.score(), answer.provider());
  }
}
