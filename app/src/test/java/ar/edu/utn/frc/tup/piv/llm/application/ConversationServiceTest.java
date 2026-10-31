package ar.edu.utn.frc.tup.piv.llm.application;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.CreateRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ConversationServiceTest {
  // findAndRegisterModules() trae JavaTimeModule (necesario para OffsetDateTime en Conversation),
  // igual que hace el ObjectMapper autoconfigurado por Spring Boot en producción.
  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", null);

  @Test
  void requiresCourseCohortAndLearner() {
    var service =
        new ConversationService(
            mock(ConversationRepository.class),
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(
            () -> service.create(
                new CreateRequest(
                    new ConversationIdentity(null, UUID.randomUUID(), null),
                    "t",
                    UUID.randomUUID(),
                    actor)))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage()).isEqualTo("courseCohortId y learnerId son obligatorios");
          assertThat(coded.errors()).containsExactly(Map.of(
              "field", "course_cohort_id", "code", "VALIDATION_REQUIRED", "params", Map.of()));
        });
  }

  @Test
  void createListsBothMissingIdentifiers() {
    var service =
        new ConversationService(
            mock(ConversationRepository.class),
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(
            () -> service.create(
                new CreateRequest(
                    new ConversationIdentity(null, null, null), "t", UUID.randomUUID(), actor)))
        .satisfies(error -> assertThat(assertCoded(
                error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY).errors())
            .extracting(e -> e.get("field"))
            .containsExactly("course_cohort_id", "learner_id"));
  }

  @Test
  void appendMessageRejectsBlankContentAsRequired() {
    var service =
        new ConversationService(
            mock(ConversationRepository.class),
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.appendMessage(UUID.randomUUID(), UUID.randomUUID(), "  "))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage()).isEqualTo("El contenido del mensaje no puede estar vacío");
          assertThat(coded.errors()).containsExactly(Map.of(
              "field", "contenido", "code", "VALIDATION_REQUIRED", "params", Map.of()));
        });
  }

  @Test
  void createsAndPersistsANewConversation() {
    var conversations = mock(ConversationRepository.class);
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var audit = mock(AuditRepository.class);
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            audit,
            mapper);

    var conversation =
        service.create(
            new CreateRequest(
                new ConversationIdentity(UUID.randomUUID(), UUID.randomUUID(), null),
                "Mi conversación",
                UUID.randomUUID(),
                actor));

    assertThat(conversation.titulo()).isEqualTo("Mi conversación");
    verify(audit)
        .record(
            org.mockito.ArgumentMatchers.eq("tutor.conversation.create"),
            any(),
            any(),
            any(),
            any());
  }

  @Test
  void retryingWithTheSameIdempotencyKeyDoesNotCreateASecondConversation() throws Exception {
    var conversations = mock(ConversationRepository.class);
    var idempotency = mock(IdempotencyRepository.class);
    UUID courseCohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var stored = Conversation.nueva(courseCohortId, learnerId, null, "Reintento");
    when(idempotency.replay(
            org.mockito.ArgumentMatchers.eq("tutor.conversation.create"), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotency,
            mock(AuditRepository.class),
            mapper);

    var conversation =
        service.create(
            new CreateRequest(
                new ConversationIdentity(courseCohortId, learnerId, null),
                "Reintento",
                UUID.randomUUID(),
                actor));

    assertThat(conversation.titulo()).isEqualTo("Reintento");
    verify(conversations, never()).save(any());
  }

  @Test
  void addingASectionToAReusedKeyIsRejected() {
    var conversations = mock(ConversationRepository.class);
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var idempotency = mock(IdempotencyRepository.class);
    var storedHash = new AtomicReference<String>();
    var storedResponse = new AtomicReference<JsonNode>();
    when(idempotency.replay(any(), any(), any(), any())).thenAnswer(invocation -> {
      String hash = invocation.getArgument(3);
      if (storedHash.get() == null) {
        storedHash.set(hash);
        return Optional.empty();
      }
      if (!storedHash.get().equals(hash)) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "Clave reutilizada")
            .withHttpStatus(422);
      }
      return Optional.of(storedResponse.get());
    });
    doAnswer(invocation -> {
      storedResponse.set(invocation.getArgument(4));
      return null;
    }).when(idempotency).complete(any(), any(), any(), any(), any());
    var service = new ConversationService(
        conversations, mock(MessageRepository.class), idempotency, mock(AuditRepository.class), mapper);
    var identity = new ConversationIdentity(UUID.randomUUID(), UUID.randomUUID(), null);
    UUID key = UUID.randomUUID();

    service.create(new CreateRequest(identity, "Conversacion", key, actor));
    assertThatThrownBy(() -> service.create(
        new CreateRequest(identity, "Conversacion", key, actor, UUID.randomUUID())))
        .satisfies(error -> assertCoded(error, "LLM_IDEMPOTENCY_KEY_REUSED",
            HttpStatus.UNPROCESSABLE_ENTITY));
    verify(conversations).save(any());
  }

  @Test
  void sectionParticipatesInIdempotencyAndIdenticalRequestsReplay() {
    var conversations = mock(ConversationRepository.class);
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var idempotency = mock(IdempotencyRepository.class);
    var storedHash = new AtomicReference<String>();
    var storedResponse = new AtomicReference<JsonNode>();
    when(idempotency.replay(any(), any(), any(), any())).thenAnswer(invocation -> {
      String hash = invocation.getArgument(3);
      if (storedHash.get() == null) {
        storedHash.set(hash);
        return Optional.empty();
      }
      if (!storedHash.get().equals(hash)) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "Clave reutilizada")
            .withHttpStatus(422);
      }
      return Optional.of(storedResponse.get());
    });
    doAnswer(invocation -> {
      storedResponse.set(invocation.getArgument(4));
      return null;
    }).when(idempotency).complete(any(), any(), any(), any(), any());
    var service = new ConversationService(
        conversations, mock(MessageRepository.class), idempotency, mock(AuditRepository.class), mapper);
    var identity = new ConversationIdentity(UUID.randomUUID(), UUID.randomUUID(), null);
    UUID key = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    var request = new CreateRequest(identity, "Conversacion", key, actor, section);

    var created = service.create(request);
    assertThat(service.create(request).id()).isEqualTo(created.id());
    assertThatThrownBy(() -> service.create(
        new CreateRequest(identity, "Conversacion", key, actor, UUID.randomUUID())))
        .satisfies(error -> assertCoded(error, "LLM_IDEMPOTENCY_KEY_REUSED",
            HttpStatus.UNPROCESSABLE_ENTITY));
    verify(conversations).save(any());
  }

  @Test
  void requestWithoutSectionRetainsLegacyHash() {
    var idempotency = mock(IdempotencyRepository.class);
    var stored = Conversation.nueva(
        UUID.fromString("00000000-0000-4000-8000-000000000001"),
        UUID.fromString("00000000-0000-4000-8000-000000000002"), null, "Conversacion");
    when(idempotency.replay(any(), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));
    var service = new ConversationService(
        mock(ConversationRepository.class), mock(MessageRepository.class), idempotency,
        mock(AuditRepository.class), mapper);
    UUID key = UUID.randomUUID();

    assertThat(service.create(new CreateRequest(
        new ConversationIdentity(stored.courseCohortId(), stored.learnerId(), null),
        "Conversacion", key, actor)).id()).isEqualTo(stored.id());
    verify(idempotency).replay(
        org.mockito.ArgumentMatchers.eq("tutor.conversation.create"),
        org.mockito.ArgumentMatchers.eq(actor), org.mockito.ArgumentMatchers.eq(key),
        org.mockito.ArgumentMatchers.eq(
            "bec4c8ed29e9d5cb2c74c9ead611985be347b72915fb38e478802fb8819aa82b"));
  }

  @Test
  void messagesThrowsWhenTheConversationDoesNotExist() {
    var conversations = mock(ConversationRepository.class);
    when(conversations.findById(any())).thenReturn(Optional.empty());
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.messages(UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void messagesThrowsOwnershipExceptionWhenRequesterIsNullAndNotTeacher() {
    var conversations = mock(ConversationRepository.class);
    UUID convId = UUID.randomUUID();
    var conv = Conversation.nueva(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "tit");
    when(conversations.findById(convId)).thenReturn(Optional.of(conv));
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.messages(convId, null))
        .isInstanceOf(ConversationOwnershipException.class);
  }

  @Test
  void appendMessageThrowsWhenTheConversationDoesNotExist() {
    var conversations = mock(ConversationRepository.class);
    when(conversations.findById(any())).thenReturn(Optional.empty());
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.appendMessage(UUID.randomUUID(), UUID.randomUUID(), "hola"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void messagesReturnsHistoryWhenLearnerIsOwner() {
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var conversation = Conversation.nueva(UUID.randomUUID(), learnerId, null, "Mi conversación");
    when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
    var expected =
        List.of(
            new Message(
                UUID.randomUUID(),
                conversationId,
                "alumno",
                "hola",
                java.time.OffsetDateTime.now()));
    when(messages.findByConversationId(conversationId)).thenReturn(expected);
    var service =
        new ConversationService(
            conversations,
            messages,
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    var result = service.messages(conversationId, learnerId);

    assertThat(result).isEqualTo(expected);
  }

  @Test
  void messagesThrowsOwnershipExceptionWhenLearnerIsNotOwner() {
    var conversations = mock(ConversationRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID ownerLearnerId = UUID.randomUUID();
    UUID strangerLearnerId = UUID.randomUUID();
    var conversation =
        Conversation.nueva(UUID.randomUUID(), ownerLearnerId, null, "Mi conversación");
    when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.messages(conversationId, strangerLearnerId))
        .isInstanceOf(ConversationOwnershipException.class)
        .hasMessage("Conversación no encontrada: " + conversationId);
  }

  @Test
  void listRequiresLearnerId() {
    var service =
        new ConversationService(
            mock(ConversationRepository.class),
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.list(null, UUID.randomUUID(), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("learnerId es obligatorio");
  }

  @Test
  void listFiltersByLearnerAndChallengeId() {
    var conversations = mock(ConversationRepository.class);
    UUID learnerId = UUID.randomUUID();
    UUID courseCohortId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    var expected = List.of(Conversation.nueva(courseCohortId, learnerId, challengeId, "Desafío"));
    when(conversations.find(learnerId, courseCohortId, challengeId)).thenReturn(expected);
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    var result = service.list(learnerId, courseCohortId, challengeId);

    assertThat(result).isEqualTo(expected);
    verify(conversations).find(learnerId, courseCohortId, challengeId);
  }

  @Test
  void appendMessageSavesAlumnoMessageWhenLearnerIsOwner() {
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var conversation =
        new Conversation(
            new Conversation.Identity(conversationId, UUID.randomUUID(), learnerId, null),
            new Conversation.Details(
                "Mi conversación", Conversation.ESTADO_ABIERTA, java.time.OffsetDateTime.now()));
    when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
    when(messages.save(any())).thenAnswer(inv -> inv.getArgument(0));
    var service =
        new ConversationService(
            conversations,
            messages,
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    Message result = service.appendMessage(conversationId, learnerId, "Mi nueva duda");

    assertThat(result.conversationId()).isEqualTo(conversationId);
    assertThat(result.rol()).isEqualTo("alumno");
    assertThat(result.contenido()).isEqualTo("Mi nueva duda");
    assertThat(result.timestamp()).isNotNull();
    verify(messages).save(any());
  }

  @Test
  void appendMessageThrowsWhenLearnerIsNotOwner() {
    var conversations = mock(ConversationRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID ownerLearnerId = UUID.randomUUID();
    UUID strangerLearnerId = UUID.randomUUID();
    var conversation =
        Conversation.nueva(UUID.randomUUID(), ownerLearnerId, null, "Mi conversación");
    when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
    var service =
        new ConversationService(
            conversations,
            mock(MessageRepository.class),
            idempotencyThatAlwaysProceeds(),
            mock(AuditRepository.class),
            mapper);

    assertThatThrownBy(() -> service.appendMessage(conversationId, strangerLearnerId, "Duda ajena"))
        .isInstanceOf(ConversationOwnershipException.class);
  }

  @Test
  void appendMessageRejectsAClosedConversationBeforeReservingTheIdempotencyKey() {
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    var idempotency = mock(IdempotencyRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var cerrada =
        Conversation.nueva(UUID.randomUUID(), learnerId, null, "Mi conversación").cerrar();
    when(conversations.findById(conversationId)).thenReturn(Optional.of(cerrada));
    var service =
        new ConversationService(
            conversations, messages, idempotency, mock(AuditRepository.class), mapper);

    assertThatThrownBy(
            () ->
                service.appendMessage(
                    conversationId, learnerId, "Mensaje", UUID.randomUUID(), actor))
        .satisfies(error -> assertCoded(
            error, "LLM_CONVERSATION_CLOSED", HttpStatus.CONFLICT))
        .hasMessageContaining("cerrada");
    verify(idempotency, never()).replay(any(), any(), any(), any());
    verify(messages, never()).save(any());
  }

  @Test
  void appendMessageReplaysWithoutSavingASecondMessage() {
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    var idempotency = mock(IdempotencyRepository.class);
    UUID conversationId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var conversation = Conversation.nueva(UUID.randomUUID(), learnerId, null, "Mi conversación");
    when(conversations.findById(conversationId)).thenReturn(Optional.of(conversation));
    var stored = Message.de(conversationId, Message.ROL_ALUMNO, "Mensaje");
    when(idempotency.replay(any(), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));
    var service =
        new ConversationService(
            conversations, messages, idempotency, mock(AuditRepository.class), mapper);

    Message result =
        service.appendMessage(conversationId, learnerId, "Mensaje", UUID.randomUUID(), actor);

    assertThat(result.id()).isEqualTo(stored.id());
    verify(messages, never()).save(any());
  }

  private IdempotencyRepository idempotencyThatAlwaysProceeds() {
    var idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    return idempotency;
  }
}
