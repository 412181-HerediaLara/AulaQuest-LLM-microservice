package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.CreateRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorWelcome;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConversationWelcomeTest {
  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", null);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final RagActiveDocumentQueryPort documents = mock(RagActiveDocumentQueryPort.class);
  private final UUID course = UUID.randomUUID();

  @Test
  void savesTheWelcomeWithTheCourseMaterialAsTheFirstTutorMessage() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(call -> call.getArgument(0));
    when(messages.save(any())).thenAnswer(call -> call.getArgument(0));
    when(documents.findActiveByCourse(course)).thenReturn(List.of(document("Unidad 1 - MSI.pdf")));

    var opened = service(new TutorWelcome(documents)).open(request(), "es");

    Message welcome = opened.welcome();
    assertThat(welcome.rol()).isEqualTo(Message.ROL_TUTOR);
    assertThat(welcome.origen()).isNull();
    assertThat(welcome.conversationId()).isEqualTo(opened.conversation().id());
    assertThat(welcome.contenido()).startsWith("¡Hola!").contains("\n- Unidad 1 - MSI.pdf");
    verify(messages).save(welcome);
  }

  @Test
  void repeatedKeyReturnsTheWelcomeAlreadySavedWithoutCreatingAnother() throws Exception {
    var original = Conversation.nueva(course, UUID.randomUUID(), null, "t");
    when(idempotency.replay(any(), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(original)));
    var student = Message.deAlumno(original.id(), "hola", null, null);
    var saved = Message.deTutor(original.id(), "¡Hola!", null, null);
    when(messages.findByConversationId(original.id())).thenReturn(List.of(saved, student));

    var opened = service(new TutorWelcome(documents)).open(request(), "es");

    assertThat(opened.conversation().id()).isEqualTo(original.id());
    assertThat(opened.welcome()).isEqualTo(saved);
    verify(messages, never()).save(any());
    verify(conversations, never()).save(any());
  }

  @Test
  void repeatedKeyOfAConversationWithoutWelcomeReturnsNone() {
    var original = Conversation.nueva(course, UUID.randomUUID(), null, "t");
    when(idempotency.replay(any(), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(original)));
    var answer = Message.deTutor(original.id(), "respuesta", Message.ORIGEN_MODELO, null);
    when(messages.findByConversationId(original.id())).thenReturn(List.of(answer));

    assertThat(service(new TutorWelcome(documents)).open(request(), "es").welcome()).isNull();
  }

  @Test
  void replayDoesNotTreatALaterTutorMessageWithoutOriginAsWelcome() {
    var original = Conversation.nueva(course, UUID.randomUUID(), null, "t");
    when(idempotency.replay(any(), any(), any(), any()))
        .thenReturn(Optional.of(mapper.valueToTree(original)));
    var first = Message.deAlumno(original.id(), "hola", null, null);
    var laterTutorMessage = Message.deTutor(original.id(), "respuesta", null, null);
    when(messages.findByConversationId(original.id())).thenReturn(List.of(first, laterTutorMessage));

    assertThat(service(new TutorWelcome(documents)).open(request(), "es").welcome()).isNull();
  }

  @Test
  void aCourseWithoutAiGetsNoWelcome() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(call -> call.getArgument(0));
    var guard = mock(ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard.class);
    when(guard.allows(course)).thenReturn(false);
    var welcome = new TutorWelcome(documents);
    welcome.setCourseAi(guard);

    var opened = service(welcome).open(request(), "es");

    assertThat(opened.conversation()).isNotNull();
    assertThat(opened.welcome()).isNull();
    verify(messages, never()).save(any());
    verify(documents, never()).findActiveByCourse(any());
  }

  @Test
  void aFailingWelcomeStillReturnsTheCreatedConversation() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(call -> call.getArgument(0));
    when(documents.findActiveByCourse(course)).thenThrow(new IllegalStateException("sin base"));

    var opened = service(new TutorWelcome(documents)).open(request(), "es");

    assertThat(opened.conversation()).isNotNull();
    assertThat(opened.welcome()).isNull();
    verify(messages, never()).save(any());
  }

  @Test
  void withoutWelcomeOnlyCreatesTheConversation() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(call -> call.getArgument(0));

    var opened = service(null).open(request(), "en");

    assertThat(opened.conversation()).isNotNull();
    assertThat(opened.welcome()).isNull();
    verify(messages, never()).save(any());
  }

  private ConversationService service(TutorWelcome welcome) {
    var service = new ConversationService(conversations, messages, idempotency,
        mock(AuditRepository.class), mapper, null);
    service.setWelcome(welcome);
    return service;
  }

  private CreateRequest request() {
    return new CreateRequest(
        new ConversationIdentity(course, UUID.randomUUID(), null), "t", UUID.randomUUID(), actor);
  }

  private RagDocument document(String name) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), course, OffsetDateTime.now()),
        new RagDocument.Metadata(name, 1L, 1, 1, ""),
        null);
  }
}
