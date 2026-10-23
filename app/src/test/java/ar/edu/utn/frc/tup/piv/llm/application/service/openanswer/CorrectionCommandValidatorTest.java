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
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", "Modelo", origin, tolerance,
            "  Rúbrica del docente  ", new OpenAnswerCorrectionCommand.RubricRef("concepto", 2)),
        DEFAULTS);

    assertThat(valid.origin()).isPresent();
    assertThat(valid.tolerance()).isEqualTo(new CoverageTolerance(0.8, 0.2, 1));
    assertThat(valid.referenceAnswer()).isEqualTo("Modelo");
    assertThat(valid.gradingInstructions()).isEqualTo("  Rúbrica del docente  ");
  }

  @Test
  void withoutOverridesTheCourseDefaultsApply() {
    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, null, null),
        DEFAULTS);

    assertThat(valid.origin()).isEmpty();
    assertThat(valid.tolerance()).isEqualTo(DEFAULTS);
  }

  @Test
  void aPartialOverrideKeepsTheOtherDefaults() {
    var tolerance = new OpenAnswerCorrectionCommand.Tolerance(null, 0.1, null);

    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, tolerance, null, null),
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
        null,
        "g".repeat(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS + 1),
        null);

    var violations = violationsOf(command);

    assertThat(violations).containsExactly(
        "question_statement supera los 2000 caracteres",
        "student_answer supera los 5000 caracteres",
        "reference_answer supera los 2000 caracteres",
        "grading_instructions supera los 4000 caracteres");
  }

  // Registro 2026-10-23: la rúbrica del docente viaja tal cual; vacía, rige la predefinida.
  @Test
  void theTeacherRubricTravelsAsWrittenAndABlankOneMeansTheDefault() {
    var withRubric = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null,
            "g".repeat(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS), null),
        DEFAULTS);
    var blank = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, "  ", null),
        DEFAULTS);

    assertThat(withRubric.gradingInstructions())
        .hasSize(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS);
    assertThat(blank.gradingInstructions()).isNull();
  }

  // rubric_ref es informativa, pero si viene tiene que identificar la rúbrica.
  @Test
  void anIncompleteRubricRefIsRejected() {
    String expected = "rubric_ref necesita un id de 1 a 100 caracteres y una version desde 1";
    for (var bad : java.util.List.of(
        new OpenAnswerCorrectionCommand.RubricRef(null, 1),
        new OpenAnswerCorrectionCommand.RubricRef(" ", 1),
        new OpenAnswerCorrectionCommand.RubricRef("x".repeat(101), 1),
        new OpenAnswerCorrectionCommand.RubricRef("concepto", null),
        new OpenAnswerCorrectionCommand.RubricRef("concepto", 0))) {
      assertThat(violationsOf(new OpenAnswerCorrectionCommand(
          COURSE, "Enunciado", "Respuesta", null, null, null, "Rúbrica", bad)))
          .as(bad.toString()).containsExactly(expected);
    }
    assertThat(CorrectionCommandValidator.validate(new OpenAnswerCorrectionCommand(
        COURSE, "Enunciado", "Respuesta", null, null, null, "Rúbrica",
        new OpenAnswerCorrectionCommand.RubricRef("x".repeat(100), 1)), DEFAULTS)).isNotNull();
  }

  // Sin el texto, rubric_ref haría evaluar con la rúbrica por defecto.
  @Test
  void aRubricRefWithoutItsTextIsRejected() {
    var ref = new OpenAnswerCorrectionCommand.RubricRef("concepto", 1);
    for (String missing : java.util.Arrays.asList(null, "", "   ")) {
      assertThat(violationsOf(new OpenAnswerCorrectionCommand(
          COURSE, "Enunciado", "Respuesta", null, null, null, missing, ref)))
          .as(String.valueOf(missing))
          .containsExactly("rubric_ref necesita grading_instructions con el texto de la rúbrica");
    }
  }

  @Test
  void missingTextsAreRequired() {
    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, null, "", null, null, null, null, null)))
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
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, origin, tolerance, null, null);
  }

  private static java.util.List<String> violationsOf(OpenAnswerCorrectionCommand command) {
    return catchThrowableOfType(
            InvalidCorrectionRequestException.class,
            () -> CorrectionCommandValidator.validate(command, DEFAULTS))
        .violations();
  }
}
