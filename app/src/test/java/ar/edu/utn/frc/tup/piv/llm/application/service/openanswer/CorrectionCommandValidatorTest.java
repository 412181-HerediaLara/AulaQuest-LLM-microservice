package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CorrectionCommandValidatorTest {

  private static final CoverageTolerance DEFAULTS = new CoverageTolerance(0.7, 0.3, 2);
  private static final UUID COURSE = UUID.randomUUID();

  @Test
  void aCompleteRequestIsValid() {
    var origin = new OpenAnswerCorrectionCommand.Origin(UUID.randomUUID(), 1);
    var tolerance = new OpenAnswerCorrectionCommand.Tolerance(0.8, 0.2, 1);

    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", "Modelo", origin, tolerance),
        DEFAULTS);

    assertThat(valid.origin()).isPresent();
    assertThat(valid.tolerance()).isEqualTo(new CoverageTolerance(0.8, 0.2, 1));
    assertThat(valid.referenceAnswer()).isEqualTo("Modelo");
  }

  @Test
  void withoutOverridesTheCourseDefaultsApply() {
    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null),
        DEFAULTS);

    assertThat(valid.origin()).isEmpty();
    assertThat(valid.tolerance()).isEqualTo(DEFAULTS);
  }

  @Test
  void aPartialOverrideKeepsTheOtherDefaults() {
    var tolerance = new OpenAnswerCorrectionCommand.Tolerance(null, 0.1, null);

    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, tolerance),
        DEFAULTS);

    assertThat(valid.tolerance()).isEqualTo(new CoverageTolerance(0.7, 0.1, 2));
  }

  @Test
  void textsOverTheirLimitAreRejectedWithoutEchoingThem() {
    var command = new OpenAnswerCorrectionCommand(
        COURSE,
        "e".repeat(CorrectionCommandValidator.STATEMENT_MAX_CHARS + 1),
        "r".repeat(CorrectionCommandValidator.ANSWER_MAX_CHARS + 1),
        "m".repeat(CorrectionCommandValidator.REFERENCE_MAX_CHARS + 1),
        null,
        null);

    var violations = violationsOf(command);

    assertThat(violations).containsExactly(
        "question_statement supera los 2000 caracteres",
        "student_answer supera los 5000 caracteres",
        "reference_answer supera los 2000 caracteres");
  }

  @Test
  void missingTextsAreRequired() {
    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, null, "", null, null, null)))
        .containsExactly("question_statement es obligatorio", "student_answer es obligatorio");
  }

  @Test
  void anIncompleteOriginIsRejected() {
    var noRequest = new OpenAnswerCorrectionCommand.Origin(null, 1);
    var noPosition = new OpenAnswerCorrectionCommand.Origin(UUID.randomUUID(), null);

    assertThat(violationsOf(command(noRequest, null))).hasSize(1);
    assertThat(violationsOf(command(noPosition, null))).hasSize(1);
  }

  @Test
  void anIncoherentToleranceIsRejected() {
    var inverted = new OpenAnswerCorrectionCommand.Tolerance(0.2, 0.8, null);

    assertThat(violationsOf(command(null, inverted)))
        .singleElement()
        .asString()
        .startsWith("tolerance no es coherente");
  }

  private static OpenAnswerCorrectionCommand command(
      OpenAnswerCorrectionCommand.Origin origin, OpenAnswerCorrectionCommand.Tolerance tolerance) {
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, origin, tolerance);
  }

  private static java.util.List<String> violationsOf(OpenAnswerCorrectionCommand command) {
    return catchThrowableOfType(
            InvalidCorrectionRequestException.class,
            () -> CorrectionCommandValidator.validate(command, DEFAULTS))
        .violations();
  }
}
