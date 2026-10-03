package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ConversationController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.CreateRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.web.server.ResponseStatusException;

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
    when(service.create(
            new CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), body.learnerId(), body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor)))
        .thenReturn(expected);
    var controller = new ConversationController(service, authorization);

    var response = controller.create(body, idempotencyKey);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(expected);
    var order = Mockito.inOrder(authorization, service);
    order.verify(authorization).requireLearner(learnerId);
    order
        .verify(service)
        .create(
            new CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), body.learnerId(), body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor));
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

    assertThat(result).isEqualTo(expected);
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
    assertThat(response.getBody()).isEqualTo(expected.paraAlumno());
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

    assertThat(result).isEqualTo(expected);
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

    assertThatThrownBy(() -> controller.create(createBody, UUID.randomUUID()))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("learnerId es obligatorio");

    assertThatThrownBy(() -> controller.list(null, null, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("learnerId es obligatorio");

    assertThatThrownBy(() -> controller.messages(convId, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("learnerId es obligatorio");

    assertThatThrownBy(
            () ->
                controller.appendMessage(
                    convId, new ConversationController.AppendMessageRequest("hola"), null, null))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("learnerId es obligatorio");
  }
}
