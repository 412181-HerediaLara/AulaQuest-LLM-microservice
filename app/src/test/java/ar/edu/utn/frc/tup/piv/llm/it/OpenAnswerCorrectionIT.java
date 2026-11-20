package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * LLM-EP12-H01 · T6: el corrector de preguntas abiertas de punta a punta contra PostgreSQL real.
 * El material sale del borrador aprobado del generador, guardado con el almacén real; la
 * idempotencia, del registro compartido. Cubre los cuatro escenarios BDD de la historia, los
 * errores esperables y que ni la respuesta del alumno ni el material lleguen a los logs.
 */
@TestPropertySource(properties = "llm.open-answer.enabled=true")
@ExtendWith(OutputCaptureExtension.class)
class OpenAnswerCorrectionIT extends AbstractGenerationIT {

  private static final String CORRECTIONS =
      "/api/llm/v1/courses/" + COHORT + "/open-answer-corrections";
  private static final String RUBRICS = "/api/llm/v1/open-answer-rubrics";
  private static final String SERVICE = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";
  // Fragmento 3 de los apuntes: "Una pila sigue la política LIFO...".
  private static final int STACK_FRAGMENT = 2;
  private static final String STATEMENT = "Explicá qué política sigue una pila y cuáles son sus operaciones.";
  private static final String COVERED_WITH_TYPO =
      "Una pila sigue la politca LIFO: el ultimo elemento en entrar es el primero en salir; sus"
          + " operaciones son apilar y desapilar.";

  @Autowired private GenerationDraftStore draftStore;
  @Autowired private AiConsumptionQueryPort consumption;

  // Escenario 1: respuesta con los términos del material, uno con typo (CA1, CA2, CA6).
  @Test
  void anAnswerThatUsesTheMaterialIsSuggestedCorrectForTheTeacher(CapturedOutput logs)
      throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);

    mvc.perform(correction(body(COVERED_WITH_TYPO, origin), UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(true))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("FULL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.reference_kind").value("GENERATOR_SOURCE"))
        // Registro 2026-11-06: las palabras del enunciado no cuentan, así que su lugar entre los
        // términos del material lo ocupa "básicas", que la respuesta no usa. Sigue siendo correcta.
        .andExpect(jsonPath("$.matched_terms", not(hasItem("pila"))))
        .andExpect(jsonPath("$.missing_terms", contains("basicas")));

    // Solo las líneas de log de la aplicación (empiezan con la fecha): MockMvc imprime la petición
    // del propio test en la consola y eso no es un log del servicio.
    List<String> appLogs =
        logs.getAll().lines().filter(line -> line.matches("^\\d{4}-\\d{2}-\\d{2}T.*")).toList();
    assertThat(appLogs)
        .isNotEmpty()
        .noneMatch(line -> line.contains("politca LIFO"))
        .noneMatch(line -> line.contains(fragmentOf(SampleCourseMaterial.NOTES).text()))
        .anyMatch(line -> line.contains("review_reason=FULL_COVERAGE"));
  }

  // Escenario 2: respuesta sin relación con el fragmento (CA3).
  @Test
  void anUnrelatedAnswerHasNoCoverage() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);

    mvc.perform(correction(
            body("Una tabla hash resuelve las colisiones con encadenamiento de claves.", origin),
            UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("NO_COVERAGE"));
  }

  // Escenario 3: cubre parte de los términos y explica el resto con otras palabras (CA4).
  @Test
  void aPartialAnswerIsInTheDoubtBand() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);

    mvc.perform(correction(
            body("La pila guarda elementos y el ultimo en entrar sale primero.", origin),
            UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"));
  }

  // Escenario 4: sin material que respalde la pregunta (CA5).
  @Test
  void withoutOriginThereIsNoSupport() throws Exception {
    mvc.perform(correction(body(COVERED_WITH_TYPO, null), UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"))
        .andExpect(jsonPath("$.reference_kind").value("NONE"))
        .andExpect(jsonPath("$.coverage").doesNotExist());
  }

  // Registro 2026-11-19 (4.110.0): sin material, la pregunta igual se corrige con los términos que dejó el
  // docente, con sus sinónimos.
  @Test
  void withoutMaterialTheTeacherTermsStillCorrectTheAnswer() throws Exception {
    var node = json.createObjectNode()
        .put("question_statement", STATEMENT)
        .put("student_answer", "Una pila es LIFO: el último en entrar sale primero; se usa push y pop.")
        .put("ai_correction", false);
    var terms = node.putArray("key_terms");
    terms.addObject().put("term", "LIFO");
    terms.addObject().put("term", "apilar").putArray("synonyms").add("push");
    terms.addObject().put("term", "desapilar").putArray("synonyms").add("pop");

    mvc.perform(correction(json.writeValueAsString(node), UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(true))
        .andExpect(jsonPath("$.reference_kind").value("NONE"))
        .andExpect(jsonPath("$.matched_terms.length()").value(3))
        .andExpect(jsonPath("$.corrector_version").value("open-answer-no-ai-v7-teacher"));
  }

  // CA7: nunca material retirado.
  @Test
  void aRetiredDocumentIsNeverUsed() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.RETIRED);

    mvc.perform(correction(body(COVERED_WITH_TYPO, origin), UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"));
  }

  // CA7: nunca material de otra cohorte.
  @Test
  void anotherCohortNeverSeesTheMaterial() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);
    String otherCohort =
        "/api/llm/v1/courses/" + SampleCourseMaterial.OTHER_COHORT + "/open-answer-corrections";

    mvc.perform(withService(post(otherCohort))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(body(COVERED_WITH_TYPO, origin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"));
  }

  @Test
  void aRetryWithTheSameKeyReturnsTheStoredResponse() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);
    UUID key = UUID.randomUUID();
    String first = mvc.perform(correction(body(COVERED_WITH_TYPO, origin), key))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();

    mvc.perform(correction(body(COVERED_WITH_TYPO, origin), key))
        .andExpect(status().isOk())
        .andExpect(content().json(first, true));

    Integer stored = jdbc.queryForObject(
        "select count(*) from llm.idempotency_requests where operation = 'open-answer-correction'"
            + " and caller_service = ? and idempotency_key = ? and response_body is not null",
        Integer.class, SERVICE, key);
    assertThat(stored).isEqualTo(1);
  }

  // L7 · CA6: con el camino con IA apagado, lo dudoso queda para el docente sin llamadas ni consumo.
  @Test
  void withTheAiPathOffNothingIsCalledNorSpent() throws Exception {
    String origin = approvedOrigin(SampleCourseMaterial.NOTES);
    BigDecimal before = consumption.consumedInCourse(COHORT, true);
    Integer graderCallsBefore = graderCalls();

    mvc.perform(correction(
            body("La pila guarda elementos y el ultimo en entrar sale primero.", origin),
            UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(graderCalls()).isEqualTo(graderCallsBefore);
    assertThat(consumption.consumedInCourse(COHORT, true)).isEqualByComparingTo(before);
  }

  @Test
  void theSameKeyWithAnotherBodyIsRejected() throws Exception {
    UUID key = UUID.randomUUID();
    mvc.perform(correction(body(COVERED_WITH_TYPO, null), key)).andExpect(status().isOk());

    mvc.perform(correction(body("Otra respuesta distinta para la misma clave.", null), key))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));
  }

  // CA8: sin enunciado se rechaza, y el pedido rechazado no consume la clave.
  @Test
  void aRequestWithoutStatementIsRejectedWithoutTakingTheKey() throws Exception {
    UUID key = UUID.randomUUID();

    mvc.perform(correction("{\"student_answer\":\"Una respuesta\"}", key))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations[0]").value("question_statement es obligatorio"));

    mvc.perform(correction(body(COVERED_WITH_TYPO, null), key)).andExpect(status().isOk());
  }

  @Test
  void aServiceWithoutTheScopeIsRejected() throws Exception {
    mvc.perform(GatewayHeaders.serviceAs(SERVICE, "llm.tutor.interact")
            .apply(post(CORRECTIONS))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(COVERED_WITH_TYPO, null)))
        .andExpect(status().isForbidden());
  }

  @Test
  void aTeacherCannotCallTheCorrectorDirectly() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PROFESSOR")
            .apply(post(CORRECTIONS))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(COVERED_WITH_TYPO, null)))
        .andExpect(status().isUnauthorized());
  }

  // L4: el editor de preguntas lista las rúbricas predefinidas con la
  // identidad que inyecta el gateway, sin llamar a ningún modelo.
  @Test
  void aTeacherListsThePredefinedRubrics() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PROFESSOR").apply(get(RUBRICS)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rubrics[0].id").value("general-criteria"))
        .andExpect(jsonPath("$.rubrics[0].default").value(true))
        .andExpect(jsonPath("$.rubrics[?(@.id == 'concept-explanation')].version").value(1));

    assertThat(graderCalls()).isZero();
  }

  @Test
  void aStudentCannotListThePredefinedRubrics() throws Exception {
    mvc.perform(GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT").apply(get(RUBRICS)))
        .andExpect(status().isForbidden());
  }

  private Integer graderCalls() {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ?"
            + " and domain = 'open_answer_grader'",
        Integer.class, COHORT);
  }

  private MockHttpServletRequestBuilder correction(String json, UUID key) {
    return withService(post(CORRECTIONS))
        .header("Idempotency-Key", key.toString())
        .content(json);
  }

  private static MockHttpServletRequestBuilder withService(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.serviceAs(SERVICE, SCOPE)
        .apply(request)
        .header("X-Request-Id", "req-open-answer-it")
        .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String body(String answer, String origin) throws Exception {
    var node = json.createObjectNode()
        .put("question_statement", STATEMENT)
        .put("student_answer", answer);
    if (origin != null) {
      node.putObject("origin").put("generation_request_id", origin).put("position", 1);
    }
    return json.writeValueAsString(node);
  }

  /** Pedido de generación con un borrador aprobado cuya pregunta 1 sale del documento dado. */
  private String approvedOrigin(MaterialDocument document) throws Exception {
    String requestId = accept(UUID.randomUUID());
    assertThat(runner.runNext()).isTrue();
    ReviewDraft draft = draftStore.saveInitialDraftIfAbsent(ReviewDraft.initial(
        UUID.randomUUID(),
        UUID.fromString(requestId),
        COHORT,
        TEACHER,
        ModelUsage.none("v1"),
        List.of(essay(fragmentOf(document))),
        Instant.parse("2026-10-16T12:00:00Z")));
    assertThat(draftStore.markApproved(COHORT, draft.id(),
        new GenerationDraftStore.DraftApproval(TEACHER, Instant.parse("2026-10-16T12:05:00Z"), 1, 0)))
        .isTrue();
    return requestId;
  }

  private static SourceFragment fragmentOf(MaterialDocument document) {
    List<SourceFragment> fragments = SampleCourseMaterial.fragmentsOf(document);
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
