package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import java.math.BigDecimal;
import java.util.List;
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
            "  Rúbrica del docente  ", new OpenAnswerCorrectionCommand.RubricRef("concepto", 2), null, null, null, null, null),
        DEFAULTS);

    assertThat(valid.origin()).isPresent();
    assertThat(valid.tolerance()).isEqualTo(new CoverageTolerance(0.8, 0.2, 1));
    assertThat(valid.referenceAnswer()).isEqualTo("Modelo");
    assertThat(valid.gradingInstructions()).isEqualTo("  Rúbrica del docente  ");
  }

  @Test
  void withoutOverridesTheCourseDefaultsApply() {
    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, null, null, null, null, null, null, null),
        DEFAULTS);

    assertThat(valid.origin()).isEmpty();
    assertThat(valid.tolerance()).isEqualTo(DEFAULTS);
  }

  @Test
  void aPartialOverrideKeepsTheOtherDefaults() {
    var tolerance = new OpenAnswerCorrectionCommand.Tolerance(null, 0.1, null);

    var valid = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, tolerance, null, null, null, null, null, null, null),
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
        null, null, null, null, null, null);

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
            "g".repeat(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS), null, null, null, null, null, null),
        DEFAULTS);
    var blank = CorrectionCommandValidator.validate(
        new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, "  ", null, null, null, null, null, null),
        DEFAULTS);

    assertThat(withRubric.gradingInstructions())
        .hasSize(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS);
    assertThat(blank.gradingInstructions()).isNull();
  }

  @Test
  void gradingInstructionsAreLimitedByCodePoints() {
    String instructions = "\uD83D\uDE00".repeat(2100);
    var valid = CorrectionCommandValidator.validate(new OpenAnswerCorrectionCommand(
        COURSE, "Enunciado", "Respuesta", null, null, null, instructions, null, null, null, null, null, null), DEFAULTS);
    assertThat(valid.gradingInstructions()).isEqualTo(instructions);
    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta",
        null, null, null, "\uD83D\uDE00".repeat(4001), null, null, null, null, null, null)))
        .containsExactly("grading_instructions supera los 4000 caracteres");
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
          COURSE, "Enunciado", "Respuesta", null, null, null, "Rúbrica", bad, null, null, null, null, null)))
          .as(bad.toString()).containsExactly(expected);
    }
    assertThat(CorrectionCommandValidator.validate(new OpenAnswerCorrectionCommand(
        COURSE, "Enunciado", "Respuesta", null, null, null, "Rúbrica",
        new OpenAnswerCorrectionCommand.RubricRef("x".repeat(100), 1), null, null, null, null, null), DEFAULTS)).isNotNull();
  }

  // Sin el texto, rubric_ref haría evaluar con la rúbrica por defecto.
  @Test
  void aRubricRefWithoutItsTextIsRejected() {
    var ref = new OpenAnswerCorrectionCommand.RubricRef("concepto", 1);
    for (String missing : java.util.Arrays.asList(null, "", "   ")) {
      assertThat(violationsOf(new OpenAnswerCorrectionCommand(
          COURSE, "Enunciado", "Respuesta", null, null, null, missing, ref, null, null, null, null, null)))
          .as(String.valueOf(missing))
          .containsExactly("rubric_ref necesita grading_instructions con el texto de la rúbrica");
    }
  }

  @Test
  void missingTextsAreRequired() {
    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, null, "", null, null, null, null, null, null, null, null, null, null)))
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

  // Registro 2026-10-31: criterios opcionales con las reglas de prácticos.
  @Test
  void validCriteriaTravelWithTheGeneralInstruction() {
    var criteria = List.of(
        new GradingCriterion("concepto", "Concepto", "Explica el concepto", new BigDecimal("60")),
        new GradingCriterion("ejemplo", "Ejemplo", "Da un ejemplo propio", new BigDecimal("40")));

    var valid = CorrectionCommandValidator.validate(new OpenAnswerCorrectionCommand(COURSE, "Enunciado",
        "Respuesta", null, null, null, "No penalizar ortografía", null, criteria, null, null, null, null), DEFAULTS);

    assertThat(valid.criteria().items()).extracting(GradingCriterion::key).containsExactly("concepto", "ejemplo");
    assertThat(valid.gradingInstructions()).isEqualTo("No penalizar ortografía");
  }

  @Test
  void withoutCriteriaTheRubricStaysASingleText() {
    var valid = CorrectionCommandValidator.validate(command(null, null), DEFAULTS);

    assertThat(valid.criteria()).isNull();
  }

  @Test
  void invalidCriteriaAreRejectedWithTheirPathAndTheOtherReasons() {
    var criteria = List.of(new GradingCriterion("concepto", "Concepto", "Explica", new BigDecimal("50")));

    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, "", "Respuesta", null, null, null, null,
        null, criteria, null, null, null, null)))
        .containsExactly("question_statement es obligatorio", "los pesos de criteria tienen que sumar 100");
    assertThat(violationsOf(new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null,
        null, null, null, List.of(), null, null, null, null)))
        .containsExactly("criteria necesita de 1 a 10 criterios");
  }

  private static OpenAnswerCorrectionCommand command(
      OpenAnswerCorrectionCommand.Origin origin, OpenAnswerCorrectionCommand.Tolerance tolerance) {
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, origin, tolerance, null, null, null, null, null, null, null);
  }

  private static java.util.List<String> violationsOf(OpenAnswerCorrectionCommand command) {
    return catchThrowableOfType(
            InvalidCorrectionRequestException.class,
            () -> CorrectionCommandValidator.validate(command, DEFAULTS))
        .violations();
  }

  // Re-análisis (2026-11-09): la aclaración del docente se recorta y en blanco no viaja.
  @Test
  void theTeacherContextIsTrimmedAndABlankOneIsNull() {
    assertThat(teacherContextOf("  Tené en cuenta el ejemplo.  ", null))
        .isEqualTo("Tené en cuenta el ejemplo.");
    assertThat(teacherContextOf("   ", null)).isNull();
    assertThat(teacherContextOf("", true)).isNull();
    assertThat(teacherContextOf(null, null)).isNull();
  }

  // El tope cuenta code points después de recortar: 1000 pasa, 1001 no, y el motivo no repite el texto.
  @Test
  void theTeacherContextIsLimitedToAThousandCharacters() {
    String emoji = "\uD83D\uDE00";
    assertThat(teacherContextOf("  " + emoji.repeat(1000) + "  ", null)).isEqualTo(emoji.repeat(1000));

    var violations = violationsOf(withTeacherContext("c".repeat(1001), true));

    assertThat(violations).containsExactly("teacher_context supera los 1000 caracteres");
  }

  // Solo sirve al camino con IA: con la IA apagada se ignora, aunque sea larga.
  @Test
  void withAiOffTheTeacherContextIsIgnored() {
    var valid = CorrectionCommandValidator.validate(withTeacherContext("c".repeat(1001), false), DEFAULTS);

    assertThat(valid.teacherContext()).isNull();
  }

  private static String teacherContextOf(String teacherContext, Boolean aiCorrection) {
    return CorrectionCommandValidator.validate(withTeacherContext(teacherContext, aiCorrection), DEFAULTS)
        .teacherContext();
  }

  private static OpenAnswerCorrectionCommand withTeacherContext(String teacherContext, Boolean aiCorrection) {
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, null, null, null,
        aiCorrection, teacherContext, null, null);
  }

  // Registro 2026-11-12: penalizaciones opcionales, con o sin criterios.
  @Test
  void validPenaltiesTravelWithOrWithoutCriteria() {
    var penalties = List.of(new GradingPenalty("ortografia", "Ortografía", "Sin faltas", new BigDecimal("30")));
    var criteria = List.of(new GradingCriterion("concepto", "Concepto", "Explica", new BigDecimal("100")));

    var withText = CorrectionCommandValidator.validate(withPenalties(penalties, null, null), DEFAULTS);
    var withCriteria = CorrectionCommandValidator.validate(withPenalties(penalties, criteria, null), DEFAULTS);

    assertThat(withText.penalties().items()).extracting(GradingPenalty::key).containsExactly("ortografia");
    assertThat(withCriteria.penalties().items()).hasSize(1);
    assertThat(withCriteria.criteria().items()).hasSize(1);
  }

  // Vacía equivale a no mandarlas; ausentes, la pregunta se corrige como antes.
  @Test
  void anEmptyListOfPenaltiesMeansNone() {
    assertThat(CorrectionCommandValidator.validate(withPenalties(List.of(), null, null), DEFAULTS).penalties())
        .isNull();
    assertThat(CorrectionCommandValidator.validate(withPenalties(null, null, null), DEFAULTS).penalties())
        .isNull();
  }

  // Como los criterios, se validan aunque la IA esté apagada.
  @Test
  void invalidPenaltiesAreRejectedWithTheirPathEvenWithAiOff() {
    var criteria = List.of(new GradingCriterion("concepto", "Concepto", "Explica", new BigDecimal("100")));
    var penalties = List.of(new GradingPenalty("concepto", "C", "D", new BigDecimal("60")),
        new GradingPenalty("largo", "L", "D", BigDecimal.ZERO));

    assertThat(violationsOf(withPenalties(penalties, criteria, false))).containsExactly(
        "penalties[0].key se repite con la de un criterio",
        "penalties[1].weight tiene que ser mayor que 0 y hasta 100");
    assertThat(violationsOf(withPenalties(List.of(new GradingPenalty("a", "A", "D", new BigDecimal("60")),
        new GradingPenalty("b", "B", "D", new BigDecimal("41"))), null, null)))
        .containsExactly("los pesos de penalties no pueden sumar más de 100");
  }

  // Registro 2026-11-19: los términos del docente son opcionales; vacíos equivalen a no mandarlos.
  @Test
  void withoutTeacherTermsTheyAreEmpty() {
    assertThat(CorrectionCommandValidator.validate(withTerms(null), DEFAULTS).keyTerms()).isEmpty();
    assertThat(CorrectionCommandValidator.validate(withTerms(List.of()), DEFAULTS).keyTerms()).isEmpty();
  }

  @Test
  void validTeacherTermsReachTheCorrection() {
    var terms = List.of(new TeacherKeyTerm("valor puntual", List.of("instante")), new TeacherKeyTerm("IA y API", null));

    var valid = CorrectionCommandValidator.validate(withTerms(terms), DEFAULTS);

    assertThat(valid.keyTerms()).containsExactlyElementsOf(terms);
  }

  @Test
  void invalidTeacherTermsAreRejectedWithTheirPath() {
    var terms = new java.util.ArrayList<TeacherKeyTerm>();
    terms.add(null);
    terms.add(new TeacherKeyTerm(" ", List.of()));
    terms.add(new TeacherKeyTerm("IA", List.of()));
    terms.add(new TeacherKeyTerm("x".repeat(101), List.of()));
    terms.add(new TeacherKeyTerm("sube", java.util.Arrays.asList("aumenta", null, "de")));
    terms.add(new TeacherKeyTerm("baja", java.util.Collections.nCopies(11, "disminuye")));

    assertThat(violationsOf(withTerms(terms))).containsExactly(
        "key_terms[0].term es obligatorio",
        "key_terms[1].term es obligatorio",
        "key_terms[2].term necesita una palabra de al menos 3 letras",
        "key_terms[3].term supera los 100 caracteres",
        "key_terms[4].synonyms[1] es obligatorio",
        "key_terms[4].synonyms[2] necesita una palabra de al menos 3 letras",
        "key_terms[5].synonyms acepta hasta 10 sinónimos");
    assertThat(violationsOf(withTerms(java.util.Collections.nCopies(51, new TeacherKeyTerm("sube", List.of())))))
        .containsExactly("key_terms acepta hasta 50 términos");
  }

  private static OpenAnswerCorrectionCommand withTerms(List<TeacherKeyTerm> terms) {
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, null, null, null,
        null, null, null, terms);
  }

  private static OpenAnswerCorrectionCommand withPenalties(List<GradingPenalty> penalties,
      List<GradingCriterion> criteria, Boolean aiCorrection) {
    return new OpenAnswerCorrectionCommand(COURSE, "Enunciado", "Respuesta", null, null, null, "Rúbrica", null,
        criteria, aiCorrection, null, penalties, null);
  }
}
