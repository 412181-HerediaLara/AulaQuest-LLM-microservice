package ar.edu.utn.frc.tup.piv.llm.application;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Pruebas de los cuatro escenarios BDD de la historia LLM-EP05-H03 (T7). El estado del desafío no
 * se valida en llm-service: lo controla practice-service, que es quien invoca al tutor. */
class ConversationH03BddTest {

  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
  private InMemoryConversationRepository conversationRepo;
  private InMemoryMessageRepository messageRepo;
  private IdempotencyRepository idempotency;
  private ConversationService conversationService;
  private CallerIdentity actor;

  @BeforeEach
  void setUp() {
    conversationRepo = new InMemoryConversationRepository();
    messageRepo = new InMemoryMessageRepository();
    idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    AuditRepository audit = mock(AuditRepository.class);

    conversationService =
        new ConversationService(conversationRepo, messageRepo, idempotency, audit, mapper);

    actor = new CallerIdentity("practice-service", UUID.randomUUID(), "req-bdd", null);
  }

  @Test
  @DisplayName("Escenario 1 — Retomar la conversación (camino correcto)")
  void escenario1_retomarConversacionCaminoFeliz() {
    // Dado: un alumno autenticado con una conversación dentro de un desafío activo y 3 mensajes
    // previos
    UUID learnerId = actor.delegatedUserId();
    UUID courseCohortId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();

    Conversation conversacion =
        conversationRepo.save(
            Conversation.nueva(courseCohortId, learnerId, challengeId, "Desafío con tutor"));

    Message m1 =
        messageRepo.save(
            new Message(
                UUID.randomUUID(),
                conversacion.id(),
                Message.ROL_ALUMNO,
                "¿Cómo resuelvo el ejercicio?",
                OffsetDateTime.now().minusMinutes(10)));
    Message m2 =
        messageRepo.save(
            new Message(
                UUID.randomUUID(),
                conversacion.id(),
                Message.ROL_TUTOR,
                "¿Qué intentaste hasta ahora?",
                OffsetDateTime.now().minusMinutes(8)));
    Message m3 =
        messageRepo.save(
            new Message(
                UUID.randomUUID(),
                conversacion.id(),
                Message.ROL_ALUMNO,
                "Intenté usar un bucle for.",
                OffsetDateTime.now().minusMinutes(5)));

    // Cuando: pide el historial de esa conversación
    List<Message> historial = conversationService.messages(conversacion.id(), learnerId);

    // Entonces: recibe los 3 mensajes en orden cronológico, identificados por rol
    assertThat(historial).hasSize(3);
    assertThat(historial.get(0).contenido()).isEqualTo(m1.contenido());
    assertThat(historial.get(0).rol()).isEqualTo(Message.ROL_ALUMNO);
    assertThat(historial.get(1).contenido()).isEqualTo(m2.contenido());
    assertThat(historial.get(1).rol()).isEqualTo(Message.ROL_TUTOR);
    assertThat(historial.get(2).contenido()).isEqualTo(m3.contenido());
    assertThat(historial.get(2).rol()).isEqualTo(Message.ROL_ALUMNO);

    // Y: puede enviar un mensaje nuevo que queda registrado como cuarto mensaje
    Message nuevoMensaje =
        conversationService.appendMessage(
            conversacion.id(), learnerId, "Pensaba sumar cada elemento a una lista.");
    assertThat(nuevoMensaje.rol()).isEqualTo(Message.ROL_ALUMNO);

    List<Message> historialActualizado = conversationService.messages(conversacion.id(), learnerId);
    assertThat(historialActualizado).hasSize(4);
    assertThat(historialActualizado.get(3).contenido())
        .isEqualTo("Pensaba sumar cada elemento a una lista.");
  }

  @Test
  @DisplayName(
      "Escenario 2 — Intento de acceder a la conversación de otro alumno (caso que debe fallar)")
  void escenario2_intentoDeAccederAConversacionAjena() {
    // Dado: un alumno autenticado que conoce el UUID de la conversación de otro alumno
    UUID alumnoDueno = UUID.randomUUID();
    UUID alumnoAjeno = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();

    Conversation conversacion =
        conversationRepo.save(
            Conversation.nueva(
                UUID.randomUUID(), alumnoDueno, challengeId, "Conversación privada"));
    messageRepo.save(
        new Message(
            UUID.randomUUID(),
            conversacion.id(),
            Message.ROL_ALUMNO,
            "Mensaje secreto",
            OffsetDateTime.now()));

    // Cuando: el alumno ajeno solicita el historial
    // Entonces: el sistema responde con ConversationOwnershipException (403), sin revelar datos
    assertThatThrownBy(() -> conversationService.messages(conversacion.id(), alumnoAjeno))
        .isInstanceOf(ConversationOwnershipException.class)
        .hasMessage("Conversación no encontrada: " + conversacion.id());

    // Y: si intenta enviar un mensaje a la conversación ajena también es rechazado
    assertThatThrownBy(
            () -> conversationService.appendMessage(conversacion.id(), alumnoAjeno, "Intrusión"))
        .isInstanceOf(ConversationOwnershipException.class);
  }

  @Test
  @DisplayName("Escenario 3 — Listado de las conversaciones propias filtrado por desafío")
  void escenario3_listadoDeConversacionesPropiasFiltradoPorDesafio() {
    // Dado: un alumno con dos conversaciones en desafíos distintos, y otro alumno con una en el
    // mismo desafío
    UUID learnerId = actor.delegatedUserId();
    UUID otroAlumno = UUID.randomUUID();
    UUID courseCohortId = UUID.randomUUID();
    UUID desafioA = UUID.randomUUID();
    UUID desafioB = UUID.randomUUID();
    Conversation propiaA =
        conversationRepo.save(Conversation.nueva(courseCohortId, learnerId, desafioA, "Duda A"));
    conversationRepo.save(Conversation.nueva(courseCohortId, learnerId, desafioB, "Duda B"));
    conversationRepo.save(Conversation.nueva(courseCohortId, otroAlumno, desafioA, "Ajena A"));

    // Cuando: lista sus conversaciones sin filtro de desafío
    // Entonces: recibe solo las suyas
    assertThat(conversationService.list(learnerId, courseCohortId, null))
        .extracting(Conversation::learnerId)
        .containsOnly(learnerId)
        .hasSize(2);

    // Y: filtrando por desafío recibe solo la de ese desafío
    assertThat(conversationService.list(learnerId, courseCohortId, desafioA))
        .extracting(Conversation::id)
        .containsExactly(propiaA.id());
  }

  @Test
  @DisplayName("Escenario 4 — Conversación cerrada (caso que debe fallar)")
  void escenario4_conversacionCerradaRechazaElMensajeYSuReintento() {
    // Dado: un alumno autenticado con una conversación propia que está cerrada y un mensaje previo
    UUID learnerId = actor.delegatedUserId();
    Conversation cerrada =
        conversationRepo.save(
            Conversation.nueva(UUID.randomUUID(), learnerId, UUID.randomUUID(), "Cerrada")
                .cerrar());
    messageRepo.save(
        new Message(
            UUID.randomUUID(),
            cerrada.id(),
            Message.ROL_ALUMNO,
            "Mensaje previo",
            OffsetDateTime.now().minusMinutes(5)));
    UUID idempotencyKey = UUID.randomUUID();

    // Cuando: envía un mensaje nuevo y lo reintenta con la misma Idempotency-Key
    // Entonces: las dos veces se rechaza por conversación cerrada (la API responde 409)
    for (int intento = 0; intento < 2; intento++) {
      assertThatThrownBy(
              () ->
                  conversationService.appendMessage(
                      cerrada.id(), learnerId, "¿Sigo?", idempotencyKey, actor))
          .satisfies(error -> assertCoded(
              error, "LLM_CONVERSATION_CLOSED", HttpStatus.CONFLICT))
          .hasMessageContaining("cerrada");
    }

    // Y: no se agrega ningún mensaje
    assertThat(messageRepo.findByConversationId(cerrada.id()))
        .extracting(Message::contenido)
        .containsExactly("Mensaje previo");

    // Y: la Idempotency-Key nunca se reserva, por eso el reintento no queda "en curso"
    verify(idempotency, never()).replay(any(), any(), any(), any());
  }

  // --- Implementaciones en memoria de repositorios para aislamiento total en tests ---

  static class InMemoryConversationRepository implements ConversationRepository {
    private final Map<UUID, Conversation> store = new ConcurrentHashMap<>();

    @Override
    public Conversation save(Conversation conversation) {
      store.put(conversation.id(), conversation);
      return conversation;
    }

    @Override
    public Optional<Conversation> findById(UUID id) {
      return Optional.ofNullable(store.get(id));
    }

    @Override
    public List<Conversation> find(UUID learnerId, UUID courseCohortId, UUID challengeId) {
      return store.values().stream()
          .filter(c -> learnerId == null || learnerId.equals(c.learnerId()))
          .filter(c -> courseCohortId == null || courseCohortId.equals(c.courseCohortId()))
          .filter(c -> challengeId == null || challengeId.equals(c.challengeId()))
          .sorted(Comparator.comparing(Conversation::createdAt).reversed())
          .toList();
    }
  }

  static class InMemoryMessageRepository implements MessageRepository {
    private final List<Message> store = new ArrayList<>();

    @Override
    public synchronized Message save(Message message) {
      store.add(message);
      return message;
    }

    @Override
    public synchronized List<Message> findByConversationId(UUID conversationId) {
      return store.stream()
          .filter(m -> m.conversationId().equals(conversationId))
          .sorted(Comparator.comparing(Message::timestamp))
          .toList();
    }
  }
}
