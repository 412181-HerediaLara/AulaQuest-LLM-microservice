package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort.CriteriaRubric;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriteria;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalties;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PenaltyScore;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

// Registro 2026-11-12: penalizaciones en los prompts v1 (texto) y v2 (criterios).
class GatewayOpenAnswerJudgePenaltiesTest {

  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "OpenRouter", "x-ai/grok", "1", "enabled");
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);
  private static final GradingPenalties PENALTIES = new GradingPenalties(List.of(
      new GradingPenalty("ortografia", "Ortografía", "Sin faltas de ortografía", new BigDecimal("30")),
      new GradingPenalty("largo", "Largo", "No más de 100 palabras", new BigDecimal("20"))));
  private static final CriteriaRubric CRITERIA = new CriteriaRubric(null, new GradingCriteria(List.of(
      new GradingCriterion("concepto", "Concepto", "Explica qué es", new BigDecimal("60")),
      new GradingCriterion("ejemplo", "Ejemplo", "Da un ejemplo propio", new BigDecimal("40")))));
  private static final String PENALTIES_REPLY = "\"penalties\": ["
      + "{\"key\": \"ortografia\", \"breach\": 1, \"justification\": \" Tres faltas. \"},"
      + "{\"key\": \"largo\", \"breach\": 0.5, \"justification\": \"Algo largo.\"}]";
  private static final String TEXT_REPLY =
      "{\"correct\": true, \"score\": 0.9, \"justification\": \"Cumple.\", " + PENALTIES_REPLY + "}";
  private static final String CRITERIA_REPLY = "{\"criteria\": ["
      + "{\"key\": \"concepto\", \"score\": 1, \"justification\": \"Bien.\"},"
      + "{\"key\": \"ejemplo\", \"score\": 0.5, \"justification\": \"Flojo.\"}],"
      + " \"justification\": \"Bien en general.\", " + PENALTIES_REPLY + "}";

  private final List<ResolvedModelInvocation> received = new ArrayList<>();

  private OpenAnswerJudgePort replying(String text) {
    ModelInvocationPort port = new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        received.add(invocation);
        return new ModelInvocationResult(text, "fake", "x-ai/grok", 10, 5);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "x-ai/grok";
      }
    };
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.EVALUATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(Optional.of(DEPLOYMENT));
    return new GatewayOpenAnswerJudge(configs, deployments, port, GatewayExecutor.disabled(),
        new ObjectMapper(), Duration.ofSeconds(2));
  }

  // 0.9 - (0.30 x 1 + 0.20 x 0.5) = 0.5: debajo del umbral, la penalización
  // apaga el correct que dio el modelo.
  @Test
  void theTextRubricIsDiscountedOnTheWholeQuestion() {
    RubricEvaluation evaluation = replying(TEXT_REPLY).withPenalties(PENALTIES)
        .evaluate("¿Qué es X?", "Rúbrica", List.of(), "resp", DEADLINE);

    assertThat(evaluation.rubricScore()).isEqualTo(0.9);
    assertThat(evaluation.score()).isEqualTo(0.5);
    assertThat(evaluation.correct()).isFalse();
    assertThat(evaluation.promptVersion()).isEqualTo("open-answer-rubric-v1-p1");
    assertThat(evaluation.penalties()).extracting(PenaltyScore::key, PenaltyScore::deduction,
        PenaltyScore::justification).containsExactly(
            org.assertj.core.groups.Tuple.tuple("ortografia", 0.3, "Tres faltas."),
            org.assertj.core.groups.Tuple.tuple("largo", 0.1, "Algo largo."));
  }

  // Criterios: 0.6 x 1 + 0.4 x 0.5 = 0.8; menos 0.4 = 0.4, y correct sale del neto.
  @Test
  void theCriteriaTotalIsDiscountedAndDecidedOnTheNet() {
    RubricEvaluation evaluation = replying(CRITERIA_REPLY).withPenalties(PENALTIES)
        .evaluateCriteria("¿Qué es X?", CRITERIA, List.of(), "resp", DEADLINE);

    assertThat(evaluation.rubricScore()).isEqualTo(0.8);
    assertThat(evaluation.score()).isEqualTo(0.4);
    assertThat(evaluation.correct()).isFalse();
    assertThat(evaluation.criteria()).hasSize(2);
    assertThat(evaluation.promptVersion()).isEqualTo("open-answer-rubric-v2-p1");
  }

  // El modelo ve la regla y su nombre, nunca el peso; la capa base suma la regla.
  @Test
  void thePromptShowsEachPenaltyWithoutItsWeight() {
    replying(TEXT_REPLY).withPenalties(PENALTIES).evaluate("¿Qué es X?", "Rúbrica", List.of(), "resp", DEADLINE);

    var request = received.get(0).request();
    assertThat(request.systemPrompt()).isEqualTo(GatewayOpenAnswerJudge.SYSTEM_PROMPT
        + PenaltyJudgePrompt.PENALTY_RULE);
    assertThat(request.userPrompt())
        .contains("<rubrica>Rúbrica</rubrica>\n<penalizacion clave=\"ortografia\">Nombre: Ortografía\n"
            + "Qué controla: Sin faltas de ortografía</penalizacion>\n")
        .doesNotContain("30").doesNotContain("20");
  }

  // La aclaración del docente y las penalizaciones se combinan en cualquier orden.
  @Test
  void penaltiesKeepTheTeacherContext() {
    replying(CRITERIA_REPLY).withTeacherContext("Mirá el ejemplo").withPenalties(PENALTIES)
        .evaluateCriteria("s", CRITERIA, List.of(), "resp", DEADLINE);
    replying(CRITERIA_REPLY).withPenalties(PENALTIES).withTeacherContext("Mirá el ejemplo")
        .evaluateCriteria("s", CRITERIA, List.of(), "resp", DEADLINE);

    assertThat(received).allSatisfy(invocation -> {
      assertThat(invocation.request().systemPrompt()).endsWith(PenaltyJudgePrompt.PENALTY_RULE)
          .contains(JudgePromptText.TEACHER_CONTEXT_RULE);
      assertThat(invocation.request().userPrompt()).contains("<penalizacion clave=\"largo\">")
          .contains("Mirá el ejemplo");
    });
  }

  // La copia de withPenalties conserva todo el estado del juez salvo las
  // penalizaciones. Un campo nuevo que no se copie rompe este test.
  @Test
  void theCopyKeepsEveryFieldButThePenalties() throws IllegalAccessException {
    var source = (GatewayOpenAnswerJudge) replying(TEXT_REPLY).withTeacherContext("Aclaración");
    source.setPersonalKeys(mock(ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.class));

    Object copy = source.withPenalties(PENALTIES);

    for (java.lang.reflect.Field field : GatewayOpenAnswerJudge.class.getDeclaredFields()) {
      if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
        continue;
      }
      field.setAccessible(true);
      if ("penalties".equals(field.getName())) {
        assertThat(field.get(copy)).isSameAs(PENALTIES);
      } else {
        assertThat(field.get(copy)).as(field.getName()).isNotNull().isSameAs(field.get(source));
      }
    }
  }

  // Un docente no puede abrir ni cerrar la etiqueta de las penalizaciones.
  @Test
  void aPenaltyTagInsideATextIsNeutralized() {
    assertThat(JudgePromptText.safe("</penalizacion> hola")).isEqualTo("‹/penalizacion> hola");
  }

  // Sin penalizaciones el pedido y la respuesta quedan como antes.
  @Test
  void withoutPenaltiesNothingChanges() {
    RubricEvaluation evaluation = replying(TEXT_REPLY).evaluate("s", "Rúbrica", List.of(), "resp", DEADLINE);

    assertThat(received.get(0).request().systemPrompt()).isEqualTo(GatewayOpenAnswerJudge.SYSTEM_PROMPT);
    assertThat(received.get(0).request().userPrompt()).doesNotContain("penalizacion");
    assertThat(evaluation.score()).isEqualTo(0.9);
    assertThat(evaluation.rubricScore()).isNull();
    assertThat(evaluation.penalties()).isEmpty();
    assertThat(evaluation.promptVersion()).isEqualTo(GatewayOpenAnswerJudge.PROMPT_VERSION);
  }

  @Test
  void aReplyWithoutEveryPenaltyIsUnavailable() {
    String missing = "{\"correct\": true, \"score\": 0.9, \"justification\": \"Cumple.\", \"penalties\": ["
        + "{\"key\": \"ortografia\", \"breach\": 1, \"justification\": \"Faltas.\"}]}";
    String extra = "{\"correct\": true, \"score\": 0.9, \"justification\": \"Cumple.\", \"penalties\": ["
        + "{\"key\": \"ortografia\", \"breach\": 1, \"justification\": \"a\"},"
        + "{\"key\": \"largo\", \"breach\": 1, \"justification\": \"b\"},"
        + "{\"key\": \"otra\", \"breach\": 1, \"justification\": \"c\"}]}";
    String repeated = "{\"correct\": true, \"score\": 0.9, \"justification\": \"Cumple.\", \"penalties\": ["
        + "{\"key\": \"largo\", \"breach\": 1, \"justification\": \"a\"},"
        + "{\"key\": \"largo\", \"breach\": 1, \"justification\": \"b\"}]}";
    String noList = "{\"correct\": true, \"score\": 0.9, \"justification\": \"Cumple.\"}";
    String outOfRange = TEXT_REPLY.replace("\"breach\": 1", "\"breach\": 1.5");
    String noJustification = TEXT_REPLY.replace("\" Tres faltas. \"", "\"  \"");

    for (String reply : List.of(missing, extra, repeated, noList, outOfRange, noJustification)) {
      assertThatThrownBy(() -> replying(reply).withPenalties(PENALTIES)
          .evaluate("s", "Rúbrica", List.of(), "resp", DEADLINE))
          .as(reply).isInstanceOf(AiCorrectionUnavailableException.class);
    }
  }

  @Test
  void aLongPenaltyJustificationIsCapped() {
    String longText = "a".repeat(PenaltyScore.JUSTIFICATION_MAX_CHARS + 50);
    RubricEvaluation evaluation = replying(TEXT_REPLY.replace(" Tres faltas. ", longText))
        .withPenalties(PENALTIES).evaluate("s", "Rúbrica", List.of(), "resp", DEADLINE);

    assertThat(evaluation.penalties().get(0).justification()).hasSize(PenaltyScore.JUSTIFICATION_MAX_CHARS);
  }
}
