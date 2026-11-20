package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OpenAnswerGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.AiCorrectionRefiner;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.ReferenceMaterialService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CriterionScore;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PenaltyScore;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceMaterial;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Contrato HTTP del corrector de preguntas abiertas tal como llega por el API Gateway. */
class OpenAnswerCorrectionControllerTest {

  private static final String TRUSTED = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";
  private static final String FRAGMENT =
      "El aislamiento garantiza que una transacción no ve los cambios intermedios de otras"
          + " transacciones concurrentes.";
  private static final String BODY =
      """
      {"question_statement":"Explicá qué garantiza el aislamiento.",
       "student_answer":"El aislamiento hace que una transaccion no vea los cambios intermedios de las concurrentes.",
       "origin":{"generation_request_id":"7c9e6679-7425-40de-944b-e07fc1f90ae7","position":3}}""";

  private final ReferenceMaterialService references = mock(ReferenceMaterialService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final AiCorrectionRefiner refiner = mock(AiCorrectionRefiner.class);
  private final UUID course = UUID.randomUUID();
  private final String path = "/api/llm/v1/courses/" + course + "/open-answer-corrections";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var properties = new OpenAnswerProperties(TRUSTED, SCOPE, 0.7, 0.3, 2, 10);
    when(refiner.refine(any(), any()))
        .thenReturn(new AiCorrectionRefiner.AiRefinement(AiOutcome.NOT_APPLIED, null, null));
    var service = new OpenAnswerCorrectionService(
        references, idempotency, new ObjectMapper(), properties, new SimpleMeterRegistry(), refiner);
    var controller = new OpenAnswerCorrectionController(
        service, new OpenAnswerGatewayAuthorization(properties));
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .addFilters(new GatewayIdentityFilter())
        .build();
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(references.referenceFor(eq(course), any(), any(), anyBoolean())).thenReturn(
        new ReferenceMaterial(ReferenceKind.GENERATOR_SOURCE, List.of(FRAGMENT)));
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aCoveredAnswerIsSuggestedCorrectAndStillNeedsReview() throws Exception {
    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(true))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("FULL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.reference_kind").value("GENERATOR_SOURCE"))
        // Registro 2026-11-06: las palabras del enunciado ("aislamiento") no cuentan como términos.
        .andExpect(jsonPath("$.matched_terms", hasItem("transaccion")))
        .andExpect(jsonPath("$.matched_terms", not(hasItem("aislamiento"))))
        .andExpect(jsonPath("$.suspect_answer").value(false))
        .andExpect(jsonPath("$.corrector_version").value("open-answer-no-ai-v2"))
        .andExpect(jsonPath("$.ai_outcome").value("NOT_APPLIED"))
        .andExpect(jsonPath("$.score").doesNotExist())
        .andExpect(jsonPath("$.justification").doesNotExist())
        .andExpect(jsonPath("$.model").doesNotExist());
  }

  @Test
  void aQuestionWithAiOffIsCorrectedOnlyWithoutAi() throws Exception {
    String aiOff = BODY.substring(0, BODY.length() - 1) + ",\"ai_correction\":false}";

    mvc.perform(asTheoreticalService(post(path)).content(aiOff))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("NOT_APPLIED"))
        .andExpect(jsonPath("$.review_reason").value("FULL_COVERAGE"));
    verify(refiner, never()).refine(any(), any());
    verify(references).referenceFor(eq(course), any(), any(), eq(false));
  }

  @Test
  void anAiCorrectionThatIsNotABooleanIsRejected() throws Exception {
    String invalid = BODY.substring(0, BODY.length() - 1) + ",\"ai_correction\":\"quizas\"}";

    mvc.perform(asTheoreticalService(post(path)).content(invalid))
        .andExpect(status().isBadRequest());
    verify(refiner, never()).refine(any(), any());
  }

  @Test
  void aQuestionToleranceTravelsToTheCorrection() throws Exception {
    String strict = BODY.substring(0, BODY.length() - 1)
        + ",\"tolerance\":{\"accept_coverage\":0.95,\"reject_coverage\":0.3,\"max_edit_distance\":2}}";

    mvc.perform(asTheoreticalService(post(path)).content(strict))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"));
  }

  // 4.109.0: los términos del docente (con sinónimos) reemplazan a los automáticos. Sin material, la pregunta
  // igual se corrige con los términos del docente.
  @Test
  void teacherTermsTravelToTheCorrection() throws Exception {
    when(references.referenceFor(eq(course), any(), any(), anyBoolean())).thenReturn(ReferenceMaterial.none());
    String withTerms = "{\"question_statement\":\"¿Qué es un Counter?\",\"student_answer\":\"Es un valor que "
        + "aumenta y se acumula.\",\"ai_correction\":false,\"key_terms\":[{\"term\":\"sube\",\"synonyms\":"
        + "[\"aumenta\"]},{\"term\":\"acumula\"}]}";

    mvc.perform(asTheoreticalService(post(path)).content(withTerms))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(true))
        .andExpect(jsonPath("$.matched_terms[0]").value("sube"))
        .andExpect(jsonPath("$.corrector_version").value(org.hamcrest.Matchers.endsWith("-teacher")));
    verify(references).referenceFor(eq(course), any(), any(), eq(false));
  }

  @Test
  void anInvalidTeacherTermIsABadRequestWithItsPath() throws Exception {
    mvc.perform(asTheoreticalService(post(path)).content("{\"question_statement\":\"Enunciado\","
            + "\"student_answer\":\"Respuesta\",\"key_terms\":[{\"term\":\"sube\",\"synonyms\":[null]}]}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("key_terms[0].synonyms[0]")));
  }

  @Test
  void withoutOriginOrToleranceTheCourseDefaultsApply() throws Exception {
    when(references.referenceFor(eq(course), eq(Optional.empty()), any(), anyBoolean())).thenReturn(ReferenceMaterial.none());

    mvc.perform(asTheoreticalService(post(path)).content(
            "{\"question_statement\":\"Enunciado\",\"student_answer\":\"Una respuesta cualquiera\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"));
  }

  @Test
  void withoutMaterialTheAnswerGoesToTheTeacherWithoutCoverage() throws Exception {
    when(references.referenceFor(eq(course), any(), any(), anyBoolean())).thenReturn(ReferenceMaterial.none());

    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"))
        .andExpect(jsonPath("$.reference_kind").value("NONE"))
        .andExpect(jsonPath("$.coverage").doesNotExist());
  }

  // 4.36.0: los criterios llegan al camino con IA y el desglose vuelve en snake_case.
  @Test
  void criteriaReachTheAiPathAndTheBreakdownComesBack() throws Exception {
    var evaluation = new RubricEvaluation(true, 0.72, "Bien.", "model-x", "open-answer-rubric-v2", List.of(
        new CriterionScore("concepto", "Concepto", new BigDecimal("60"), 0.9, "Explica."),
        new CriterionScore("ejemplo", "Ejemplo", new BigDecimal("40"), 0.45, "Flojo.")));
    var verdict = new CorrectionVerdict(true, true, ReviewReason.RUBRIC_MET, 1.0, List.of(), List.of());
    when(refiner.refine(any(), any())).thenReturn(new AiCorrectionRefiner.AiRefinement(AiOutcome.APPLIED, verdict, evaluation));

    mvc.perform(asTheoreticalService(post(path)).content("""
            {"question_statement":"Explicá el aislamiento.","student_answer":"Una no ve a la otra.",
             "grading_instructions":"No penalizar ortografía",
             "criteria":[{"key":"concepto","name":"Concepto","description":"Explica","weight":60},
                         {"key":"ejemplo","name":"Ejemplo","description":"Da un ejemplo","weight":40}]}"""))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.score").value(0.72))
        .andExpect(jsonPath("$.corrector_version").value("open-answer-ai-v3"))
        .andExpect(jsonPath("$.prompt_version").value("open-answer-rubric-v2"))
        .andExpect(jsonPath("$.criteria_scores[0].key").value("concepto"))
        .andExpect(jsonPath("$.criteria_scores[0].weight").value(60))
        .andExpect(jsonPath("$.criteria_scores[1].score").value(0.45))
        .andExpect(jsonPath("$.criteria_scores[1].justification").value("Flojo."));

    var question = ArgumentCaptor.forClass(AiCorrectionRefiner.AiQuestion.class);
    verify(refiner).refine(question.capture(), any());
    assertThat(question.getValue().criteria().items()).extracting(GradingCriterion::key)
        .containsExactly("concepto", "ejemplo");
  }

  @Test
  void withoutCriteriaTheBreakdownDoesNotTravel() throws Exception {
    var evaluation = new RubricEvaluation(true, 1.0, "Bien.", "model-x", "open-answer-rubric-v1");
    var verdict = new CorrectionVerdict(true, true, ReviewReason.RUBRIC_MET, 1.0, List.of(), List.of());
    when(refiner.refine(any(), any())).thenReturn(new AiCorrectionRefiner.AiRefinement(AiOutcome.APPLIED, verdict, evaluation));

    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.corrector_version").value("open-answer-ai-v2"))
        .andExpect(jsonPath("$.criteria_scores").doesNotExist());
  }

  // 4.80.0: las penalizaciones llegan al camino con IA y vuelven el neto,
  // la rúbrica antes de descontar y cada descuento en snake_case.
  @Test
  void penaltiesReachTheAiPathAndTheDiscountComesBack() throws Exception {
    var evaluation = new RubricEvaluation(false, 0.5, "Bien.", "model-x", "open-answer-rubric-v1-p1", List.of(),
        0.8, List.of(new PenaltyScore("ortografia", "Ortografía", new BigDecimal("30"), 1, 0.3, "Faltas.")));
    var verdict = new CorrectionVerdict(false, true, ReviewReason.RUBRIC_NOT_MET, 1.0, List.of(), List.of());
    when(refiner.refine(any(), any())).thenReturn(
        new AiCorrectionRefiner.AiRefinement(AiOutcome.APPLIED, verdict, evaluation));

    mvc.perform(asTheoreticalService(post(path)).content("""
            {"question_statement":"Explicá el aislamiento.","student_answer":"Una no ve a la otra.",
             "penalties":[{"key":"ortografia","name":"Ortografía","description":"Sin faltas","weight":30}]}"""))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.score").value(0.5))
        .andExpect(jsonPath("$.rubric_score").value(0.8))
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.prompt_version").value("open-answer-rubric-v1-p1"))
        .andExpect(jsonPath("$.penalty_scores[0].key").value("ortografia"))
        .andExpect(jsonPath("$.penalty_scores[0].name").value("Ortografía"))
        .andExpect(jsonPath("$.penalty_scores[0].weight").value(30))
        .andExpect(jsonPath("$.penalty_scores[0].breach").value(1.0))
        .andExpect(jsonPath("$.penalty_scores[0].deduction").value(0.3))
        .andExpect(jsonPath("$.penalty_scores[0].justification").value("Faltas."));

    var question = ArgumentCaptor.forClass(AiCorrectionRefiner.AiQuestion.class);
    verify(refiner).refine(question.capture(), any());
    assertThat(question.getValue().penalties().items()).extracting(GradingPenalty::key)
        .containsExactly("ortografia");
  }

  @Test
  void withoutPenaltiesTheDiscountDoesNotTravel() throws Exception {
    var evaluation = new RubricEvaluation(true, 1.0, "Bien.", "model-x", "open-answer-rubric-v1");
    var verdict = new CorrectionVerdict(true, true, ReviewReason.RUBRIC_MET, 1.0, List.of(), List.of());
    when(refiner.refine(any(), any())).thenReturn(
        new AiCorrectionRefiner.AiRefinement(AiOutcome.APPLIED, verdict, evaluation));

    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rubric_score").doesNotExist())
        .andExpect(jsonPath("$.penalty_scores").doesNotExist());
  }

  @Test
  void invalidPenaltiesAreABadRequestWithTheirPathAndDoNotReserveTheKey() throws Exception {
    mvc.perform(asTheoreticalService(post(path)).content("""
            {"question_statement":"Explicá.","student_answer":"Respuesta.",
             "penalties":[{"key":"a","name":"A","description":"D","weight":60},
                          null,
                          {"key":"b","name":"B","description":"D","weight":0}]}"""))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations", contains(
            "penalties[1] es obligatorio",
            "penalties[2].weight tiene que ser mayor que 0 y hasta 100")));

    verify(idempotency, never()).replay(anyString(), any(), any(), anyString());
  }

  // 4.71.0: teacher_context llega al camino con IA y nunca vuelve en la respuesta.
  @Test
  void theTeacherContextIsAcceptedAndNotReturned() throws Exception {
    String withContext = BODY.substring(0, BODY.length() - 1) + ",\"teacher_context\":\"  Pedía dos ejemplos.  \"}";

    mvc.perform(asTheoreticalService(post(path)).content(withContext))
        .andExpect(status().isOk())
        .andExpect(content().string(not(containsString("Pedía dos ejemplos."))))
        .andExpect(jsonPath("$.teacher_context").doesNotExist());
    var question = org.mockito.ArgumentCaptor.forClass(AiCorrectionRefiner.AiQuestion.class);
    verify(refiner).refine(question.capture(), any());
    org.assertj.core.api.Assertions.assertThat(question.getValue().teacherContext())
        .isEqualTo("Pedía dos ejemplos.");
  }

  // Más de 1000 caracteres después de recortar: 400 sin repetir el texto ni reservar la clave.
  @Test
  void aTeacherContextOverTheLimitIsABadRequest() throws Exception {
    String tooLong = BODY.substring(0, BODY.length() - 1) + ",\"teacher_context\":\"" + "c".repeat(1001) + "\"}";

    mvc.perform(asTheoreticalService(post(path)).content(tooLong))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.violations", hasItem("teacher_context supera los 1000 caracteres")))
        .andExpect(content().string(not(containsString("ccccc"))));
    verify(idempotency, never()).replay(anyString(), any(), any(), anyString());
  }

  @Test
  void anExtremeWeightIsRejectedQuicklyWithItsPath() {
    assertTimeoutPreemptively(Duration.ofSeconds(30), () ->
        mvc.perform(asTheoreticalService(post(path)).content("""
            {"question_statement":"Pregunta","student_answer":"Respuesta",
             "criteria":[{"key":"a","name":"A","description":"D","weight":1E-100000000}]}"""))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.violations", hasItem("criteria[0].weight supera los 100 decimales"))));
  }

  @Test
  void invalidCriteriaAreABadRequestWithTheirPathAndDoNotReserveTheKey() throws Exception {
    mvc.perform(asTheoreticalService(post(path)).content("""
            {"question_statement":"Explicá.","student_answer":"Respuesta.",
             "criteria":[{"key":"concepto","name":"Concepto","description":"Explica","weight":60},
                         null,
                         {"key":"concepto","name":"Otro","description":"Otro","weight":40}]}"""))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations", contains(
            "criteria[1] es obligatorio",
            "criteria[2].key se repite")));

    verify(idempotency, never()).replay(anyString(), any(), any(), anyString());
  }

  @Test
  void anInvalidRequestListsEveryViolationWithoutReservingTheKey() throws Exception {
    mvc.perform(asTheoreticalService(post(path))
            .content("{\"question_statement\":\" \",\"origin\":{\"position\":0}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations", contains(
            "question_statement es obligatorio",
            "student_answer es obligatorio",
            "origin necesita generation_request_id y una position desde 1")))
        .andExpect(jsonPath("$.request_id").value("req-1"));

    verify(idempotency, never()).replay(anyString(), any(), any(), anyString());
  }

  @Test
  void aMissingIdempotencyKeyIsRejected() throws Exception {
    mvc.perform(post(path)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", TRUSTED)
            .header("X-Service-Scopes", SCOPE)
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void aServiceWithoutTheScopeIsUnauthorized() throws Exception {
    mvc.perform(post(path)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", TRUSTED)
            .header("X-Service-Scopes", "llm.tutor.interact")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isUnauthorized());

    verify(references, never()).referenceFor(any(), any(), any(), anyBoolean());
  }

  @Test
  void anotherServiceIsUnauthorized() throws Exception {
    mvc.perform(post(path)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", SCOPE)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theSameKeyWhileTheFirstRequestRunsIsAConflict() throws Exception {
    when(idempotency.replay(anyString(), any(), any(), anyString()))
        .thenThrow(
            new CodedException(
                CatalogCodes.LLM_REQUEST_IN_PROGRESS, "La solicitud original sigue en curso"));

    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("request_in_progress"))
        .andExpect(jsonPath("$.code").value("LLM_REQUEST_IN_PROGRESS"));
  }

  @Test
  void theSameKeyWithAnotherBodyIsRejected() throws Exception {
    when(idempotency.replay(anyString(), any(), any(), anyString()))
        .thenThrow(
            new CodedException(
                CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
                "La Idempotency-Key fue usada con otro payload"));

    mvc.perform(asTheoreticalService(post(path)).content(BODY))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"))
        .andExpect(jsonPath("$.code").value("LLM_IDEMPOTENCY_KEY_REUSED"));
  }

  @Test
  void anUnreadableBodyIsRejected() throws Exception {
    mvc.perform(asTheoreticalService(post(path)).content("{no es json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  private MockHttpServletRequestBuilder asTheoreticalService(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Request-Id", "req-1")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }
}
