package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

/** Contrato HTTP del pedido de generación tal como llega por el API Gateway. */
class GenerationRequestControllerTest {
  private static final String TRUSTED = "admin-service";
  private static final String SCOPE = "llm.generator.manage";
  private static final String KEY = "6f9619ff-8b86-d011-b42d-00c04fc964ff";
  private static final String BODY =
      """
      {"kind":"THEORY","total_questions":10,
       "type_percent":{"MULTIPLE_CHOICE":60,"TRUE_FALSE":20,"OPEN_ANSWER":20},
       "difficulty_percent":{"MEDIUM":100},
       "documents":[{"document_id":"11111111-1111-1111-1111-111111111111","page_from":1,"page_to":3}],
       "focus_topic":"listas","instructions":"Preguntas cortas"}""";

  private final GenerationRequestService service = mock(GenerationRequestService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final String base = "/api/llm/v1/courses/" + course + "/generation-requests";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var controller =
        new GenerationRequestController(
            service, new GeneratorGatewayAuthorization(TRUSTED, SCOPE), courses, "/api/llm");
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", teacher.toString())
        .header("X-Request-Id", "req-1")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private GenerationRequest pending() {
    return GenerationFixtures.request(GenerationStatus.PENDING, 0);
  }

  @Test
  void aValidRequestIsAcceptedAsPendingWithItsLocation() throws Exception {
    var request = pending();
    when(service.request(eq(course), any(), eq(UUID.fromString(KEY)), any()))
        .thenReturn(new GenerationRequestService.Accepted(request, true));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isAccepted())
        .andExpect(header().string("Location", base + "/" + request.id()))
        .andExpect(jsonPath("$.id").value(request.id().toString()))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.kind").value("THEORY"))
        .andExpect(jsonPath("$.total_questions").value(10))
        .andExpect(jsonPath("$.attempts").value(0))
        .andExpect(jsonPath("$.instructions").doesNotExist())
        .andExpect(jsonPath("$.failure_code").doesNotExist());
    verify(courses).requireGenerationTeacher(eq(course), any());
  }

  @Test
  void theBodyReachesTheServiceWithEveryField() throws Exception {
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(pending(), true));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY)).andExpect(status().isAccepted());

    verify(service)
        .request(
            eq(course),
            org.mockito.ArgumentMatchers.argThat(
                command ->
                    command.totalQuestions() == 10
                        && command.documents().size() == 1
                        && command.documents().get(0).pageTo() == 3
                        && "listas".equals(command.focusTopic())
                        && "Preguntas cortas".equals(command.instructions())
                        && command.typePercent().size() == 3
                        && command.difficultyPercent().size() == 1),
            eq(UUID.fromString(KEY)),
            org.mockito.ArgumentMatchers.argThat(actor -> teacher.equals(actor.delegatedUserId())));
  }

  @Test
  void aNullDocumentReachesTheServiceAsAnEmptyRangeSoTheValidatorRejectsIt() throws Exception {
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(pending(), true));
    String withNull = BODY.replaceAll("\"documents\":\\[.*?],", "\"documents\":[null],");

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(withNull))
        .andExpect(status().isAccepted());

    verify(service)
        .request(
            eq(course),
            org.mockito.ArgumentMatchers.argThat(
                command ->
                    command.documents().equals(List.of(new DocumentRange(null, null, null)))),
            eq(UUID.fromString(KEY)),
            any());
  }

  @Test
  void aRepeatedRequestAnswersOkWithTheExistingOne() throws Exception {
    var request = pending();
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(request, false));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"))
        .andExpect(jsonPath("$.id").value(request.id().toString()));
  }

  @Test
  void anInvalidRequestAnswers400WithEveryViolation() throws Exception {
    when(service.request(any(), any(), any(), any()))
        .thenThrow(new InvalidGenerationRequestException(List.of("primera", "segunda")));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations[0]").value("primera"))
        .andExpect(jsonPath("$.violations[1]").value("segunda"))
        .andExpect(jsonPath("$.request_id").value("req-1"));
  }

  @Test
  void aUsedUpQuotaAnswers429WithRetryAfterAndTheReason() throws Exception {
    when(service.request(any(), any(), any(), any()))
        .thenThrow(new QuotaExceededException("generator", 3600, "Alcanzaste el cupo de 3 pedidos por día"));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "3600"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.error").value("quota_exceeded"))
        .andExpect(jsonPath("$.function").value("generator"))
        .andExpect(jsonPath("$.retry_after").value(3600))
        .andExpect(jsonPath("$.detail").value("Alcanzaste el cupo de 3 pedidos por día"));
  }

  @Test
  void aKeyUsedWithAnotherRequestAnswers422() throws Exception {
    when(service.request(any(), any(), any(), any())).thenThrow(new IdempotencyKeyReusedException());

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));
  }

  @Test
  void aMissingOrMalformedIdempotencyKeyAnswers400() throws Exception {
    mvc.perform(asTeacher(post(base)).content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Falta el header obligatorio Idempotency-Key."));
    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", "no-es-uuid").content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void anUnknownKindOrQuestionTypeOrABrokenBodyAnswers400() throws Exception {
    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY.replace("THEORY", "OTHER")))
        .andExpect(status().isBadRequest());
    mvc.perform(
            asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY.replace("OPEN_ANSWER", "RIDDLE")))
        .andExpect(status().isBadRequest());
    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content("{\"kind\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void whoIsNotATeacherOfTheCourseGets403AndNothingIsCreated() throws Exception {
    doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "no"))
        .when(courses)
        .requireGenerationTeacher(eq(course), any());

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error").value("forbidden"));
    mvc.perform(asTeacher(get(base))).andExpect(status().isForbidden());
    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void anotherServiceOrAMissingScopeIsRejectedByTheGatewayIdentity() throws Exception {
    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "otro-service")
                .header("X-Service-Scopes", SCOPE)
                .header("X-Delegated-User", teacher.toString())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", TRUSTED)
                .header("X-Service-Scopes", "llm.rag.query")
                .header("X-Delegated-User", teacher.toString())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());
    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void theStatusShowsEveryStateWithItsFailureAndDatesAndNoTopLevelInstructions() throws Exception {
    var base = pending();
    var failed =
        new GenerationRequest(
            base.id(),
            base.courseCohortId(),
            base.requestedBy(),
            base.spec(),
            new GenerationRequest.State(
                GenerationStatus.FAILED,
                3,
                new GenerationRequest.Failure("GENERATION_FAILED", "La generación falló"),
                Instant.parse("2026-10-02T10:00:00Z"),
                Instant.parse("2026-10-02T10:05:00Z"),
                Instant.parse("2026-10-02T10:06:00Z")),
            base.trace());
    when(service.get(eq(course), eq(failed.id()), any())).thenReturn(failed);

    mvc.perform(asTeacher(get(this.base + "/" + failed.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.attempts").value(3))
        .andExpect(jsonPath("$.failure_code").value("GENERATION_FAILED"))
        .andExpect(jsonPath("$.failure_detail").value("La generación falló"))
        .andExpect(jsonPath("$.created_at").exists())
        .andExpect(jsonPath("$.started_at").exists())
        .andExpect(jsonPath("$.finished_at").exists())
        .andExpect(jsonPath("$.instructions").doesNotExist());
  }

  @Test
  void theStatusCarriesTheParametersToRetryWithSnakeCaseLowercaseKeys() throws Exception {
    var request = pending();
    var documentId = request.spec().scope().documents().get(0).documentId();
    when(service.get(eq(course), eq(request.id()), any())).thenReturn(request);

    mvc.perform(asTeacher(get(base + "/" + request.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.parameters.type_percent.multiple_choice").value(60))
        .andExpect(jsonPath("$.parameters.type_percent.true_false").value(20))
        .andExpect(jsonPath("$.parameters.type_percent.open_answer").value(20))
        .andExpect(jsonPath("$.parameters.type_percent.short_answer").doesNotExist())
        .andExpect(jsonPath("$.parameters.difficulty_percent.medium").value(100))
        .andExpect(jsonPath("$.parameters.documents[0].document_id").value(documentId.toString()))
        .andExpect(jsonPath("$.parameters.documents[0].page_from").value(1))
        .andExpect(jsonPath("$.parameters.documents[0].page_to").value(2))
        .andExpect(jsonPath("$.parameters.focus_topic").value("listas"))
        .andExpect(jsonPath("$.parameters.instructions").value("Preguntas cortas"))
        .andExpect(jsonPath("$.parameters.kind").doesNotExist())
        .andExpect(jsonPath("$.parameters.total_questions").doesNotExist());
  }

  @Test
  void theAbsentOptionalParametersAreNotSent() throws Exception {
    var original = pending();
    var documentId = UUID.randomUUID();
    var bare =
        new GenerationRequest(
            original.id(),
            original.courseCohortId(),
            original.requestedBy(),
            new GenerationSpec(
                GenerationKind.THEORY,
                original.spec().plan(),
                new MaterialScope(List.of(new DocumentRange(documentId, null, null)), null),
                null,
                GenerationFixtures.SEED),
            original.state(),
            original.trace());
    when(service.get(eq(course), eq(bare.id()), any())).thenReturn(bare);

    var json =
        mvc.perform(asTeacher(get(base + "/" + bare.id())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.parameters.documents[0].document_id").value(documentId.toString()))
            .andReturn()
            .getResponse()
            .getContentAsString();

    org.assertj.core.api.Assertions.assertThat(json)
        .doesNotContain("page_from", "page_to", "focus_topic", "instructions");
  }

  @Test
  void theParametersAreAlsoInTheCreationAndTheListAnswers() throws Exception {
    var request = pending();
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(request, true));
    when(service.list(eq(course), any())).thenReturn(List.of(request));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(jsonPath("$.parameters.instructions").value("Preguntas cortas"))
        .andExpect(jsonPath("$.parameters.type_percent.multiple_choice").value(60));
    mvc.perform(asTeacher(get(base)))
        .andExpect(jsonPath("$.items[0].parameters.instructions").value("Preguntas cortas"))
        .andExpect(jsonPath("$.items[0].parameters.difficulty_percent.medium").value(100));
  }

  @Test
  void aRequestThatDoesNotExistOrIsAnotherTeachersAnswers404() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.get(eq(course), eq(id), any()))
        .thenThrow(new ResourceNotFoundException("El pedido de generación no existe"));

    mvc.perform(asTeacher(get(base + "/" + id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"));
  }

  @Test
  void aRequestWithoutDistributionStillSendsNone() throws Exception {
    var request = pending();
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(request, true));

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(BODY))
        .andExpect(jsonPath("$.parameters.type_percent.multiple_choice").value(60))
        .andExpect(jsonPath("$.parameters.distribution").doesNotExist());

    var command =
        org.mockito.ArgumentCaptor.forClass(GenerationRequestService.Command.class);
    org.mockito.Mockito.verify(service).request(any(), command.capture(), any(), any());
    org.assertj.core.api.Assertions.assertThat(command.getValue().distribution()).isEmpty();
  }

  @Test
  void aDistributionReachesTheServiceWithoutPercents() throws Exception {
    var request = pending();
    when(service.request(any(), any(), any(), any()))
        .thenReturn(new GenerationRequestService.Accepted(request, true));
    String body =
        """
        {"kind":"THEORY","total_questions":3,
         "distribution":[{"type":"MULTIPLE_CHOICE","easy":2,"medium":1,"hard":0}],
         "documents":[{"document_id":"11111111-1111-1111-1111-111111111111"}]}""";

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(body));

    var command =
        org.mockito.ArgumentCaptor.forClass(GenerationRequestService.Command.class);
    org.mockito.Mockito.verify(service).request(any(), command.capture(), any(), any());
    org.assertj.core.api.Assertions.assertThat(command.getValue().distribution())
        .containsExactly(
            new ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution(
                ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType.MULTIPLE_CHOICE, 2, 1, 0));
  }

  @Test
  void anUnknownTypeInADistributionIsRejected() throws Exception {
    String body =
        """
        {"kind":"THEORY","total_questions":1,
         "distribution":[{"type":"NOT_A_TYPE","easy":1,"medium":0,"hard":0}],
         "documents":[{"document_id":"11111111-1111-1111-1111-111111111111"}]}""";

    mvc.perform(asTeacher(post(base)).header("Idempotency-Key", KEY).content(body))
        .andExpect(status().is4xxClientError());
  }

  @Test
  void theListSaysTheLastDraftOfEachRequestThatHasOne() throws Exception {
    var withDraft = GenerationFixtures.request(GenerationStatus.READY, 1);
    var withoutDraft = pending();
    when(service.list(eq(course), any())).thenReturn(List.of(withDraft, withoutDraft));
    when(service.draftSummaries(course, List.of(withDraft, withoutDraft)))
        .thenReturn(
            java.util.Map.of(
                withDraft.id(),
                new ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftSummary(
                    2,
                    ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus.IN_REVIEW,
                    1,
                    4,
                    10)));

    mvc.perform(asTeacher(get(base)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].status").value("READY"))
        .andExpect(jsonPath("$.items[0].draft.version").value(2))
        .andExpect(jsonPath("$.items[0].draft.status").value("IN_REVIEW"))
        .andExpect(jsonPath("$.items[0].draft.counts.pending").value(1))
        .andExpect(jsonPath("$.items[0].draft.counts.approved").value(4))
        .andExpect(jsonPath("$.items[0].draft.counts.discarded").value(10))
        .andExpect(jsonPath("$.items[1].draft").doesNotExist());
  }

  @Test
  void theStatusOfOneRequestDoesNotChange() throws Exception {
    var request = GenerationFixtures.request(GenerationStatus.READY, 1);
    when(service.get(eq(course), eq(request.id()), any())).thenReturn(request);

    mvc.perform(asTeacher(get(base + "/" + request.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("READY"))
        .andExpect(jsonPath("$.draft").doesNotExist());
  }

  @Test
  void theListReturnsTheTeachersRequests() throws Exception {
    var first = pending();
    var second = GenerationFixtures.request(GenerationStatus.READY, 1);
    when(service.list(eq(course), any())).thenReturn(List.of(first, second));

    mvc.perform(asTeacher(get(base)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].status").value("PENDING"))
        .andExpect(jsonPath("$.items[1].status").value("READY"));
  }
}
