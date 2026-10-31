package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ConversationController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.ConversationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.MessageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.CreateRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class ConversationControllerTest {

  @Test
  void authorizesBeforeCreatingAConversation() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);
    var body =
        new ConversationController.CreateRequest(
            UUID.randomUUID(), learnerId, null, "Mi conversación");
    var idempotencyKey = UUID.randomUUID();
    var expected = Conversation.nueva(body.courseCohortId(), body.learnerId(), null, body.titulo());
    when(service.open(
            new CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), body.learnerId(), body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor), "es"))
        .thenReturn(new ConversationService.Opened(expected, null));
    var controller = new ConversationController(service, authorization);

    var response = controller.create(body, idempotencyKey, null);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(ConversationResponse.from(expected));
    var order = Mockito.inOrder(authorization, service);
    order.verify(authorization).requireLearner(learnerId);
    order
        .verify(service)
        .open(
            new CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), body.learnerId(), body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor), "es");
  }

  @Test
  void authorizesBeforeListingConversations() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(learnerId))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID courseCohortId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    var expected = List.of(Conversation.nueva(courseCohortId, learnerId, challengeId, "t"));
    when(service.list(learnerId, courseCohortId, challengeId)).thenReturn(expected);
    var controller = new ConversationController(service, authorization);

    var result = controller.list(learnerId, courseCohortId, challengeId);

    assertThat(result).isEqualTo(expected.stream().map(ConversationResponse::from).toList());
    verify(authorization).requireLearner(learnerId);
    verify(service).list(learnerId, courseCohortId, challengeId);
  }

  @Test
  void authorizesBeforeAppendingMessage() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(learnerId))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID conversationId = UUID.randomUUID();
    var expected =
        new Message(
            UUID.randomUUID(), conversationId, "alumno", "hola tutor", OffsetDateTime.now());
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(service.appendMessage(
            conversationId,
            learnerId,
            "hola tutor",
            new ConversationService.AppendContext(null, actor, null)))
        .thenReturn(expected);
    var controller = new ConversationController(service, authorization);

    var response =
        controller.appendMessage(
            conversationId,
            new ConversationController.AppendMessageRequest("hola tutor", learnerId),
            null,
            null);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(MessageResponse.from(expected.paraAlumno()));
    verify(authorization).requireLearner(learnerId);
    verify(service)
        .appendMessage(
            conversationId,
            learnerId,
            "hola tutor",
            new ConversationService.AppendContext(null, actor, null));
  }

  @Test
  void appendsWithAttemptIdAndReturnsParaAlumno() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);

    UUID conversationId = UUID.randomUUID();
    Message fullMsg =
        new Message(
            new Message.Core(UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now()),
            new Message.Audit(attemptId, "trace-1", Message.ORIGEN_MODELO),
            new Message.Execution("gpt-4o", "v1", 100L, null));

    when(service.appendMessage(
            conversationId,
            learnerId,
            "hola",
            new ConversationService.AppendContext(idempotencyKey, actor, attemptId)))
        .thenReturn(fullMsg);

    var controller = new ConversationController(service, authorization);
    var response =
        controller.appendMessage(
            conversationId,
            new ConversationController.AppendMessageRequest("hola", learnerId, attemptId),
            null,
            idempotencyKey);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().attemptId()).isEqualTo(attemptId);
    assertThat(response.getBody().traceId()).isNull();
    assertThat(response.getBody().origen()).isNull();
    assertThat(response.getBody().modelo()).isNull();
  }

  @Test
  void messagesReturnsMaskedForStudentAndFullForTeacher() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    UUID conversationId = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);

    Message fullMsg =
        new Message(
            new Message.Core(UUID.randomUUID(), conversationId, "tutor", "pista", OffsetDateTime.now()),
            new Message.Audit(UUID.randomUUID(), "trace-123", Message.ORIGEN_MODELO),
            new Message.Execution("gpt-4o", "v1", 80L, null));

    when(service.messages(conversationId, learnerId)).thenReturn(List.of(fullMsg));

    var controller = new ConversationController(service, authorization);

    // Alumno regular: metadatos de auditoría internos omitidos
    when(authorization.isTeacher()).thenReturn(false);
    var studentResult = controller.messages(conversationId, learnerId);
    assertThat(studentResult).hasSize(1);
    assertThat(studentResult.get(0).contenido()).isEqualTo("pista");
    assertThat(studentResult.get(0).traceId()).isNull();
    assertThat(studentResult.get(0).origen()).isNull();

    // Docente: metadatos completos preservados
    when(authorization.isTeacher()).thenReturn(true);
    when(authorization.teacherCourseIds()).thenReturn(Set.of("curso-1"));
    when(service.messages(conversationId, learnerId, Set.of("curso-1"), true))
        .thenReturn(List.of(fullMsg));

    var teacherResult = controller.messages(conversationId, learnerId);
    assertThat(teacherResult).hasSize(1);
    assertThat(teacherResult.get(0).traceId()).isEqualTo("trace-123");
    assertThat(teacherResult.get(0).origen()).isEqualTo(Message.ORIGEN_MODELO);
    assertThat(teacherResult.get(0).modelo()).isEqualTo("gpt-4o");
  }

  @Test
  void authorizesBeforeReadingMessages() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(learnerId))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID conversationId = UUID.randomUUID();
    var expected =
        List.of(
            new Message(UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now()));
    when(service.messages(conversationId, learnerId)).thenReturn(expected);
    var controller = new ConversationController(service, authorization);

    var result = controller.messages(conversationId, learnerId);

    assertThat(result).isEqualTo(expected.stream().map(MessageResponse::from).toList());
    verify(authorization).requireLearner(learnerId);
    verify(service).messages(conversationId, learnerId);
  }

  @Test
  void missingLearnerIdThrowsBadRequestOnAllRoutes() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    when(authorization.requireLearner(null))
        .thenReturn(new CallerIdentity("practice-service", null, null, null));
    var controller = new ConversationController(service, authorization);

    UUID convId = UUID.randomUUID();
    var createBody = new ConversationController.CreateRequest(UUID.randomUUID(), null, null, "t");

    assertThatThrownBy(() -> controller.create(createBody, UUID.randomUUID(), null))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("learnerId es obligatorio");
    assertThatThrownBy(() -> controller.create(createBody, UUID.randomUUID(), null))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
              assertThat(e.errors()).singleElement().satisfies(error ->
                  assertThat(error).containsEntry("field", "learnerId")
                      .containsEntry("code", "VALIDATION_REQUIRED"));
            });

    assertThatThrownBy(() -> controller.list(null, null, null))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("learnerId es obligatorio");

    assertThatThrownBy(() -> controller.messages(convId, null))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("learnerId es obligatorio");

    assertThatThrownBy(
            () ->
                controller.appendMessage(
                    convId, new ConversationController.AppendMessageRequest("hola"), null, null))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("learnerId es obligatorio");
  }

  @Test
  void serializesTheConversationWireWithExactlyTheSnakeCaseKeys() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(any()))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID courseCohortId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    when(service.open(any(), any()))
        .thenReturn(new ConversationService.Opened(
            Conversation.nueva(courseCohortId, learnerId, challengeId, "Duda"), null));
    var controller = new ConversationController(service, authorization);
    var mvc = standaloneMvc(controller);

    var response =
        mvc.perform(
                post("/api/llm/tutor/conversations")
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"course_cohort_id\":\""
                            + courseCohortId
                            + "\",\"learner_id\":\""
                            + learnerId
                            + "\",\"challenge_id\":\""
                            + challengeId
                            + "\",\"titulo\":\"Duda\"}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();

    assertThat(wireKeys(response.getContentAsString()))
        .containsExactlyInAnyOrder(
            "id",
            "course_cohort_id",
            "learner_id",
            "challenge_id",
            "titulo",
            "estado",
            "created_at");
  }

  @Test
  void createReturnsTheWelcomeMessageInTheRequestedLanguage() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(any()))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID courseCohortId = UUID.randomUUID();
    var conversation = Conversation.nueva(courseCohortId, learnerId, null, "Duda");
    var welcome = Message.deTutor(conversation.id(), "Hi!\n- MSI.pdf", null, null);
    when(service.open(any(), Mockito.eq("en")))
        .thenReturn(new ConversationService.Opened(conversation, welcome));
    var mvc = standaloneMvc(new ConversationController(service, authorization));

    var response =
        mvc.perform(
                post("/api/llm/tutor/conversations")
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"course_cohort_id\":\"" + courseCohortId + "\",\"learner_id\":\""
                        + learnerId + "\",\"titulo\":\"Duda\"}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();

    assertThat(wireKeys(response.getContentAsString())).contains("welcome_message");
    assertThat(response.getContentAsString()).contains("\"welcome_message\":\"Hi!\\n- MSI.pdf\"");
  }

  @Test
  void serializesTheMessageWireWithExactlyTheSnakeCaseKeys() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    when(authorization.requireLearner(any()))
        .thenReturn(new CallerIdentity("practice-service", learnerId, null, null));
    UUID conversationId = UUID.randomUUID();
    when(service.messages(any(), any()))
        .thenReturn(
            List.of(
                new Message(
                    UUID.randomUUID(),
                    conversationId,
                    Message.ROL_ALUMNO,
                    "hola",
                    OffsetDateTime.now())));
    var controller = new ConversationController(service, authorization);
    var mvc = standaloneMvc(controller);

    var response =
        mvc.perform(
                get("/api/llm/tutor/conversations/" + conversationId + "/messages")
                    .param("learner_id", learnerId.toString()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();

    assertThat(wireKeys(response.getContentAsString()))
        .containsExactlyInAnyOrder(
            "id",
            "conversation_id",
            "rol",
            "contenido",
            "timestamp",
            "attempt_id",
            "trace_id",
            "origen",
            "modelo",
            "prompt_version",
            "latencia_ms",
            "motivo_incidente");
  }

  @Test
  void createsConversationWithSectionReturns201() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID sectionId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);
    var conv = Conversation.nueva(cohortId, learnerId, null, "Conversación con sección");
    when(service.open(any(), any()))
        .thenReturn(new ConversationService.Opened(conv, null));

    var controller = new ConversationController(service, authorization);
    var mvc = standaloneMvc(controller);

    String payload = """
        {
          "course_cohort_id": "%s",
          "learner_id": "%s",
          "titulo": "Conversación con sección",
          "course_section_id": "%s"
        }
        """.formatted(cohortId, learnerId, sectionId);

    mvc.perform(
            post("/api/llm/tutor/conversations")
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
        .andExpect(status().isCreated());

    verify(service).open(
        new CreateRequest(
            new ConversationIdentity(cohortId, learnerId, null),
            "Conversación con sección",
            idempotencyKey,
            actor,
            sectionId),
        "es");
  }

  @Test
  void createsConversationWithoutSectionReturns201() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);
    var conv = Conversation.nueva(cohortId, learnerId, null, "Conversación sin sección");
    when(service.open(any(), any()))
        .thenReturn(new ConversationService.Opened(conv, null));

    var controller = new ConversationController(service, authorization);
    var mvc = standaloneMvc(controller);

    String payload = """
        {
          "course_cohort_id": "%s",
          "learner_id": "%s",
          "titulo": "Conversación sin sección"
        }
        """.formatted(cohortId, learnerId);

    mvc.perform(
            post("/api/llm/tutor/conversations")
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
        .andExpect(status().isCreated());

    verify(service).open(
        new CreateRequest(
            new ConversationIdentity(cohortId, learnerId, null),
            "Conversación sin sección",
            idempotencyKey,
            actor,
            null),
        "es");
  }

  @Test
  void rejectsInvalidUuidForCourseSectionIdWith400() throws Exception {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    var controller = new ConversationController(service, authorization);
    var mvc = standaloneMvc(controller);

    String payload = """
        {
          "course_cohort_id": "%s",
          "learner_id": "%s",
          "titulo": "Inválido",
          "course_section_id": "not-a-valid-uuid"
        }
        """.formatted(UUID.randomUUID(), UUID.randomUUID());

    mvc.perform(
            post("/api/llm/tutor/conversations")
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
        .andExpect(status().isBadRequest());
  }

  @Test
  void idempotencyReplaysConversationWithSameKey() {
    var service = mock(ConversationService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    UUID learnerId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID sectionId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    var actor = new CallerIdentity("practice-service", learnerId, null, null);
    when(authorization.requireLearner(learnerId)).thenReturn(actor);
    var conv = Conversation.nueva(cohortId, learnerId, null, "Idempotente");
    when(service.open(any(), any()))
        .thenReturn(new ConversationService.Opened(conv, null));

    var controller = new ConversationController(service, authorization);
    var body = new ConversationController.CreateRequest(
        cohortId, learnerId, null, "Idempotente", sectionId);

    var res1 = controller.create(body, idempotencyKey, "es");
    var res2 = controller.create(body, idempotencyKey, "es");

    assertThat(res1.getStatusCode().value()).isEqualTo(201);
    assertThat(res2.getStatusCode().value()).isEqualTo(201);
    assertThat(res1.getBody()).isEqualTo(res2.getBody());
  }

  private static MockMvc standaloneMvc(ConversationController controller) {
    return MockMvcBuilders.standaloneSetup(controller)
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }

  private static Set<String> wireKeys(String json) throws Exception {
    var node = new ObjectMapper().readTree(json);
    if (node.isArray()) {
      node = node.get(0);
    }
    Set<String> keys = new LinkedHashSet<>();
    node.fieldNames().forEachRemaining(keys::add);
    return keys;
  }
}
