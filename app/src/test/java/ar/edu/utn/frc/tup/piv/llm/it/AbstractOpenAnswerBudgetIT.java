package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Base de los ITs de L7 (G03): el corrector con su camino con IA y el corte por bolsa del curso
 * encendidos, contra PostgreSQL real. La evaluación con la rúbrica es la real (registro
 * 2026-10-23): pasa por el AI Gateway con el modelo fake del evaluador, que responde en el formato
 * de la rúbrica, con un precio por token para que cada llamada cueste y quede en el registro. El
 * modo del curso se simula para fijar cada escenario. El corte por bolsa del evaluador queda
 * apagado: el corrector usa su propio interruptor.
 */
@TestPropertySource(properties = {
  "llm.open-answer.enabled=true",
  "llm.open-answer.ai.enabled=true",
  "llm.open-answer.ai.course-budget.enabled=true",
  "llm.gateway.pricing.usd-per-1k-tokens.fake=1.0"
})
abstract class AbstractOpenAnswerBudgetIT extends AbstractGenerationIT {

  protected static final String GRADER = "open_answer_grader";
  // Las reglas sin IA la dejan en PARTIAL_COVERAGE: en un curso con IA y saldo pasa a IA.
  protected static final String PARAPHRASE =
      "La pila guarda elementos y el ultimo en entrar sale primero.";
  private static final String SERVICE = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";
  private static final int STACK_FRAGMENT = 2;
  protected static final String STATEMENT =
      "Explicá qué política sigue una pila y cuáles son sus operaciones.";

  @Autowired private GenerationDraftStore draftStore;
  @Autowired private AiConsumptionQueryPort consumption;

  @BeforeEach
  void courseWithAi() {
    when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
    cleanTheCourse();
  }

  @AfterEach
  void leaveTheCourseClean() {
    cleanTheCourse();
  }

  /** @return lo gastado en el curso, como lo suma la bolsa */
  protected BigDecimal consumed() {
    return consumption.consumedInCourse(COHORT, true);
  }

  /** @return llamadas del corrector registradas con el curso */
  protected int graderCalls() {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?",
        Integer.class, COHORT, GRADER);
  }

  /** @return costo registrado de las llamadas del corrector en el curso */
  protected BigDecimal graderCost() {
    return jdbc.queryForObject(
        "select coalesce(sum(cost_usd), 0) from llm.ai_call_log where course_cohort_id = ?"
            + " and domain = ?",
        BigDecimal.class, COHORT, GRADER);
  }

  /** La bolsa es append-only: cada prueba fija su total como una versión nueva.
   * @param totalUsd total vigente de la bolsa del curso */
  protected void fixTotal(String totalUsd) {
    jdbc.update(
        "insert into llm.course_ai_budget (course_cohort_id, version, total_usd, reason,"
            + " created_by) select ?, coalesce(max(version), 0) + 1, ?, 'prueba', ?"
            + " from llm.course_ai_budget where course_cohort_id = ?",
        COHORT, new BigDecimal(totalUsd), TEACHER, COHORT);
  }

  /** @param costUsd gasto previo del curso, de otra función */
  protected void spend(String costUsd) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, 'TUTOR', 'fake', 'fake', 'tutor',"
            + " ?, true, 10, 10, ?, 5, 'OK', 1)",
        Timestamp.from(Instant.now()), COHORT, new BigDecimal(costUsd));
  }

  protected MockHttpServletRequestBuilder correction(String answer) throws Exception {
    return correctionIn(COHORT, answer);
  }

  /**
   * El origen siempre es de COHORT: pedido en otra cohorte, la pregunta queda sin material.
   *
   * @param cohort cohorte de la ruta del pedido
   * @param answer respuesta del alumno
   */
  protected MockHttpServletRequestBuilder correctionIn(UUID cohort, String answer)
      throws Exception {
    var node = json.createObjectNode()
        .put("question_statement", STATEMENT)
        .put("student_answer", answer);
    node.putObject("origin").put("generation_request_id", approvedOrigin()).put("position", 1);
    return GatewayHeaders.serviceAs(SERVICE, SCOPE)
        .apply(post("/api/llm/v1/courses/" + cohort + "/open-answer-corrections"))
        .header("X-Request-Id", "req-open-answer-budget-it")
        .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(node));
  }

  private void cleanTheCourse() {
    jdbc.update("delete from llm.ai_call_log where course_cohort_id = ?", COHORT);
  }

  /** Pedido de generación con un borrador aprobado cuya pregunta 1 sale de los apuntes. */
  private String approvedOrigin() throws Exception {
    CourseAiMode configured = modes.modeOf(COHORT);
    when(modes.modeOf(COHORT)).thenReturn(CourseAiMode.AI_ENABLED);
    try {
      return approvedOriginWithAi();
    } finally {
      when(modes.modeOf(COHORT)).thenReturn(configured);
    }
  }

  /** El pedido de generación se crea con IA: un curso sin IA no genera (409). */
  private String approvedOriginWithAi() throws Exception {
    String requestId = accept(UUID.randomUUID());
    assertThat(runner.runNext()).isTrue();
    ReviewDraft draft = draftStore.saveInitialDraftIfAbsent(ReviewDraft.initial(
        UUID.randomUUID(),
        UUID.fromString(requestId),
        COHORT,
        TEACHER,
        ModelUsage.none("v1"),
        List.of(essay(stackFragment())),
        Instant.parse("2026-10-17T12:00:00Z")));
    assertThat(draftStore.markApproved(COHORT, draft.id(),
        new GenerationDraftStore.DraftApproval(TEACHER, Instant.parse("2026-10-17T12:05:00Z"), 1, 0)))
        .isTrue();
    return requestId;
  }

  private static SourceFragment stackFragment() {
    List<SourceFragment> fragments = SampleCourseMaterial.fragmentsOf(SampleCourseMaterial.NOTES);
    return fragments.get(Math.min(STACK_FRAGMENT, fragments.size() - 1));
  }

  private static ReviewedQuestion essay(SourceFragment source) {
    return new ReviewedQuestion(
        UUID.randomUUID(),
        1,
        QuestionType.OPEN_ANSWER,
        Difficulty.MEDIUM,
        STATEMENT,
        new QuestionAnswer.Essay("La pila es LIFO y sus operaciones son apilar y desapilar."),
        ReviewStatus.APPROVED,
        false,
        0,
        List.of(),
        source);
  }
}
