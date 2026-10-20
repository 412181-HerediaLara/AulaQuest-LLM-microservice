package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerSimilarityPort;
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
 * Base de los ITs del juez del corrector (LLM-EP12-H02 · T5 y plazo): el juez es el real, por el
 * AI Gateway con el modelo fake del evaluador y contra PostgreSQL real. La similitud y el modo del
 * curso se simulan: la similitud deja cada respuesta en la zona gris, donde decide el juez.
 */
@TestPropertySource(properties = {
  "llm.open-answer.enabled=true",
  "llm.open-answer.ai.enabled=true"
})
abstract class AbstractOpenAnswerGraderIT extends AbstractGenerationIT {

  /** Dominio del corrector en el registro de llamadas. */
  protected static final String GRADER = "open_answer_grader";
  /** Similitud de la zona gris con los umbrales por defecto (0.6 a 0.85). */
  protected static final double GRAY = 0.7;
  // Las reglas sin IA la dejan en PARTIAL_COVERAGE: en un curso con IA pasa a IA.
  protected static final String PARAPHRASE =
      "La pila guarda elementos y el ultimo en entrar sale primero.";
  private static final String CORRECTIONS =
      "/api/llm/v1/courses/" + COHORT + "/open-answer-corrections";
  private static final String SERVICE = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";
  private static final int STACK_FRAGMENT = 2;
  private static final String STATEMENT =
      "Explicá qué política sigue una pila y cuáles son sus operaciones.";

  @Autowired private GenerationDraftStore draftStore;
  @MockitoBean protected OpenAnswerSimilarityPort similarity;
  @MockitoBean protected CourseAiModePort modes;

  @BeforeEach
  void courseWithAi() {
    when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
    cleanTheCourse();
  }

  @AfterEach
  void leaveTheCourseClean() {
    cleanTheCourse();
  }

  /** @param function función del gateway
   * @return llamadas del corrector registradas con el curso para esa función */
  protected int graderCalls(String function) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?"
            + " and function_key = ?",
        Integer.class, COHORT, GRADER, function);
  }

  /** @param function función del gateway
   * @param outcome resultado registrado
   * @return llamadas del corrector con ese resultado */
  protected int graderCalls(String function, String outcome) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?"
            + " and function_key = ? and outcome = ?",
        Integer.class, COHORT, GRADER, function, outcome);
  }

  protected MockHttpServletRequestBuilder correction(String answer) throws Exception {
    var node = json.createObjectNode()
        .put("question_statement", STATEMENT)
        .put("student_answer", answer);
    node.putObject("origin").put("generation_request_id", approvedOrigin()).put("position", 1);
    return GatewayHeaders.serviceAs(SERVICE, SCOPE)
        .apply(post(CORRECTIONS))
        .header("X-Request-Id", "req-open-answer-grader-it")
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
    String requestId = accept(UUID.randomUUID());
    assertThat(runner.runNext()).isTrue();
    ReviewDraft draft = draftStore.saveInitialDraftIfAbsent(ReviewDraft.initial(
        UUID.randomUUID(),
        UUID.fromString(requestId),
        COHORT,
        TEACHER,
        ModelUsage.none("v1"),
        List.of(essay(stackFragment())),
        Instant.parse("2026-10-18T12:00:00Z")));
    assertThat(draftStore.markApproved(COHORT, draft.id(),
        new GenerationDraftStore.DraftApproval(TEACHER, Instant.parse("2026-10-18T12:05:00Z"), 1, 0)))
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
        QuestionType.ESSAY,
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
