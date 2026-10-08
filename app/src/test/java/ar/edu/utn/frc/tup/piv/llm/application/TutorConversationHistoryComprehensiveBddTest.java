package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.CreateRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorQuotaPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Suite exhaustiva de pruebas BDD para el ciclo completo de conversaciones e historial
 * del Tutor Inteligente (Historias de Usuario LLM-EP05-H02 y LLM-EP05-H03).
 * <p>
 * Valida los acuerdos técnicos alcanzados con Tema 05 (practice-service):
 * <ul>
 *   <li>A1: Consulta inicial de conversaciones al abrir un desafío (lista vacía [] o histórica).</li>
 *   <li>A1: Recuperación de historial de mensajes en orden cronológico ascendente.</li>
 *   <li>A1: Continuidad contextual en interactions reutilizando el conversacion_id.</li>
 *   <li>A2: Delegación del ciclo de vida del desafío a practice-service.</li>
 *   <li>A5: Filtrado estricto de seguridad con Message.paraAlumno(), ocultando auditoría interna.</li>
 *   <li>A5: Aislamiento estricto entre alumnos con respuesta 404 anti-enumeración.</li>
 * </ul>
 *
 * @author Lázaro Nieto Luchini
 */
@DisplayName("BDD Exhaustivo — Conversaciones e Historial del Tutor (H02 / H03)")
class TutorConversationHistoryComprehensiveBddTest {

  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
  private InMemoryConversationRepository conversationRepo;
  private InMemoryMessageRepository messageRepo;
  private AuditRepository auditRepo;
  private IdempotencyRepository idempotencyRepo;
  private ConversationService conversationService;
  private ModelInvocationService modelInvocationService;
  private TutorInteractionService tutorInteractionService;
  private CallerIdentity callerActor;

  @BeforeEach
  void setUp() {
    conversationRepo = new InMemoryConversationRepository();
    messageRepo = new InMemoryMessageRepository();
    auditRepo = mock(AuditRepository.class);
    idempotencyRepo = mock(IdempotencyRepository.class);
    modelInvocationService = mock(ModelInvocationService.class);

    when(idempotencyRepo.replay(any(), any(), any(), any())).thenReturn(Optional.empty());

    conversationService =
        new ConversationService(conversationRepo, messageRepo, idempotencyRepo, auditRepo, mapper);

    TutorQuotaPolicy quotaPolicy = new TutorQuotaPolicy(null, 15, false);

    tutorInteractionService =
        new TutorInteractionService(
            modelInvocationService,
            new TutorInteractionService.Bookkeeping(idempotencyRepo, auditRepo, mapper),
            new TutorInteractionService.ConversationStore(conversationRepo, messageRepo),
            mock(TutorMetrics.class),
            8000L,
            quotaPolicy);

    callerActor =
        new CallerIdentity("practical-challenge-service", UUID.randomUUID(), "req-comprehensive-bdd", null);
  }

  // =========================================================================
  // SECCIÓN 1: APERTURA DE DESAFÍO Y CONSULTA DE CONVERSACIONES (H02 / A1)
  // =========================================================================

  @Nested
  @DisplayName("Escenario 1: Apertura inicial del desafío y consulta de conversaciones")
  class ChallengeOpeningScenarios {

    /**
     * Valida que cuando un alumno ingresa por primera vez a un desafío práctico,
     * el endpoint GET /conversations responde una lista vacía [], indicando al frontend
     * que debe renderizar la interfaz de chat en blanco lista para la primera pregunta.
     */
    @Test
    @DisplayName("GIVEN un alumno nuevo en un desafío WHEN consulta conversaciones THEN retorna lista vacía")
    void givenNewLearnerInChallenge_whenListingConversations_thenReturnEmptyList() {
      // GIVEN: Un alumno y un desafío sin registros previos en la plataforma
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID courseCohortId = UUID.randomUUID();

      // WHEN: practice-service solicita las conversaciones existentes del alumno en ese desafío
      List<Conversation> result = conversationService.list(learnerId, courseCohortId, challengeId);

      // THEN: La lista resultante está vacía y lista para inicializar el chat
      assertThat(result).isNotNull().isEmpty();
    }

    /**
     * Valida que cuando un alumno ya tiene una conversación previa en el desafío,
     * la consulta devuelve la conversación existente con su UUID para retomar la sesión.
     */
    @Test
    @DisplayName("GIVEN una conversación existente WHEN consulta por desafío THEN retorna dicha conversación")
    void givenExistingConversation_whenListingByChallenge_thenReturnExistingConversation() {
      // GIVEN: Una conversación registrada previamente para el alumno y desafío
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID courseCohortId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();

      Conversation previa =
          new Conversation(
              new Conversation.Identity(convId, courseCohortId, learnerId, challengeId),
              new Conversation.Details("Consulta de Recursión", "ABIERTA", OffsetDateTime.now()));
      conversationRepo.save(previa);

      // WHEN: Se consulta el listado con los filtros correspondientes
      List<Conversation> result = conversationService.list(learnerId, courseCohortId, challengeId);

      // THEN: Retorna exactamente la conversación previamente registrada
      assertThat(result)
          .hasSize(1)
          .first()
          .satisfies(c -> {
            assertThat(c.id()).isEqualTo(convId);
            assertThat(c.learnerId()).isEqualTo(learnerId);
            assertThat(c.challengeId()).isEqualTo(challengeId);
            assertThat(c.titulo()).isEqualTo("Consulta de Recursión");
          });
    }

    /**
     * Valida la idempotencia estricta en la creación explícita de conversaciones:
     * Si la misma petición de alta se repite con la misma Idempotency-Key,
     * no se crea un duplicado en base de datos.
     */
    @Test
    @DisplayName("GIVEN una petición de creación repetida WHEN se envía con la misma Idempotency-Key THEN no duplica")
    void givenRepeatedCreationRequest_whenSameIdempotencyKey_thenDoNotDuplicate() {
      // GIVEN: Petición de alta válida con su clave de idempotencia
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID courseCohortId = UUID.randomUUID();
      UUID idempotencyKey = UUID.randomUUID();
      UUID convId = UUID.randomUUID();

      CreateRequest request =
          new CreateRequest(
              new ConversationIdentity(courseCohortId, learnerId, challengeId),
              "Dudas con árboles binarios",
              idempotencyKey,
              callerActor);

      Conversation convExistente = new Conversation(
              new Conversation.Identity(convId, courseCohortId, learnerId, challengeId),
              new Conversation.Details("Dudas con árboles binarios", "ABIERTA", OffsetDateTime.now()));

      // Simular que el repositorio de idempotencia YA tiene un registro procesado para esta clave
      when(idempotencyRepo.replay(eq("tutor.conversation.create"), any(), eq(idempotencyKey), any()))
          .thenReturn(Optional.of(mapper.valueToTree(convExistente)));

      // WHEN: Se ejecuta la creación
      Conversation resultado = conversationService.create(request);

      // THEN: Se retorna exactamente la instancia recuperada del caché de idempotencia
      assertThat(resultado.id()).isEqualTo(convId);
      // Se garantiza que NUNCA se guardó un duplicado en base de datos
      assertThat(conversationRepo.findAll()).isEmpty();
    }
  }

  // =========================================================================
  // SECCIÓN 2: RECUPERACIÓN CRONOLÓGICA DEL HISTORIAL DE MENSAJES (H02 / H03)
  // =========================================================================

  @Nested
  @DisplayName("Escenario 2: Historial cronológico y ordenamiento de turnos")
  class MessageHistoryOrderingScenarios {

    /**
     * Valida que el historial de mensajes de una conversación se recupere
     * estrictamente ordenado de forma cronológica ascendente (del más antiguo al más reciente),
     * independientemente del orden en que hayan sido insertados en la base de datos.
     */
    @Test
    @DisplayName("GIVEN mensajes persistidos en desorden WHEN se pide el historial THEN retorna orden ascendente")
    void givenMessagesSavedOutOfOrder_whenGettingHistory_thenReturnChronologicalOrder() {
      // GIVEN: Una conversación con 4 mensajes insertados de forma desordenada
      UUID learnerId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();
      conversationRepo.save(
          new Conversation(
              new Conversation.Identity(convId, UUID.randomUUID(), learnerId, UUID.randomUUID()),
              new Conversation.Details("Pilas y Colas", "ABIERTA", OffsetDateTime.now())));

      OffsetDateTime t0 = OffsetDateTime.now().minusMinutes(20);
      OffsetDateTime t1 = OffsetDateTime.now().minusMinutes(15);
      OffsetDateTime t2 = OffsetDateTime.now().minusMinutes(10);
      OffsetDateTime t3 = OffsetDateTime.now().minusMinutes(5);

      // Inserción intencionalmente desordenada
      messageRepo.save(new Message(UUID.randomUUID(), convId, Message.ROL_TUTOR, "Respuesta 2", t2));
      messageRepo.save(new Message(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "¿Cómo funciona el pop?", t1));
      messageRepo.save(new Message(UUID.randomUUID(), convId, Message.ROL_TUTOR, "Respuesta final", t3));
      messageRepo.save(new Message(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "Hola tutor", t0));

      // WHEN: Se recupera el historial de mensajes para el alumno
      List<Message> historial = conversationService.messages(convId, learnerId);

      // THEN: Los mensajes se encuentran exactamente en orden t0 -> t1 -> t2 -> t3
      assertThat(historial).hasSize(4);
      assertThat(historial.get(0).contenido()).isEqualTo("Hola tutor");
      assertThat(historial.get(1).contenido()).isEqualTo("¿Cómo funciona el pop?");
      assertThat(historial.get(2).contenido()).isEqualTo("Respuesta 2");
      assertThat(historial.get(3).contenido()).isEqualTo("Respuesta final");
    }

    /**
     * Valida la recuperación de la ventana reciente de mensajes (últimos turnos)
     * utilizada por el tutor para alimentar el contexto socrático del prompt.
     */
    @Test
    @DisplayName("GIVEN una conversación extensa WHEN se solicitan los turnos recientes THEN retorna la ventana correcta")
    void givenLongConversation_whenQueryingRecentWindow_thenReturnLastWindowMessages() {
      // GIVEN: Una conversación con 6 mensajes persistidos
      UUID convId = UUID.randomUUID();
      OffsetDateTime base = OffsetDateTime.now().minusMinutes(30);

      for (int i = 1; i <= 6; i++) {
        messageRepo.save(
            new Message(
                UUID.randomUUID(),
                convId,
                i % 2 == 1 ? Message.ROL_ALUMNO : Message.ROL_TUTOR,
                "Mensaje turno " + i,
                base.plusMinutes(i)));
      }

      // WHEN: Se consulta la ventana de los últimos 3 mensajes
      List<Message> recientes = messageRepo.findRecentByConversationId(convId, 3);

      // THEN: Devuelve exactamente los turnos 4, 5 y 6 conservando el orden cronológico
      assertThat(recientes).hasSize(3);
      assertThat(recientes)
          .extracting(Message::contenido)
          .containsExactly("Mensaje turno 4", "Mensaje turno 5", "Mensaje turno 6");
    }
  }

  // =========================================================================
  // SECCIÓN 3: AISLAMIENTO, SEGURIDAD Y PRIVACIDAD (H03 / A5 / ANTI-ENUMERACIÓN)
  // =========================================================================

  @Nested
  @DisplayName("Escenario 3: Aislamiento entre alumnos y filtrado de metadatos")
  class SecurityAndPrivacyScenarios {

    /**
     * Valida el criterio CA5 de H03 (anti-enumeración de recursos):
     * Si un alumno intenta acceder al historial de una conversación que pertenece a otro alumno,
     * el servicio lanza ConversationOwnershipException ("Conversación no encontrada"),
     * evitando revelar si el identificador existe o pertenece a otro usuario.
     */
    @Test
    @DisplayName("GIVEN una conversación ajena WHEN un alumno intenta ver su historial THEN rechaza con 404 uniforme")
    void givenForeignConversation_whenLearnerRequestsHistory_thenThrowNotFoundException() {
      // GIVEN: Una conversación perteneciente legítimamente al Alumno A
      UUID alumnoA = UUID.randomUUID();
      UUID alumnoB = UUID.randomUUID();
      UUID convId = UUID.randomUUID();

      conversationRepo.save(
          new Conversation(
              new Conversation.Identity(convId, UUID.randomUUID(), alumnoA, UUID.randomUUID()),
              new Conversation.Details("Privada Alumno A", "ABIERTA", OffsetDateTime.now())));

      messageRepo.save(
          new Message(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "Duda privada de A", OffsetDateTime.now()));

      // WHEN & THEN: El Alumno B intenta consultar el historial de convId
      assertThatThrownBy(() -> conversationService.messages(convId, alumnoB))
          .isInstanceOf(ConversationOwnershipException.class)
          .hasMessageContaining("no encontrada");
    }

    /**
     * Valida que consultar una conversación inexistente responde el mismo error 404
     * con mensaje idéntico al de una conversación ajena, garantizando anti-enumeración.
     */
    @Test
    @DisplayName("GIVEN un conversationId inexistente WHEN se pide historial THEN responde 404 con mensaje idéntico")
    void givenNonExistentConversation_whenRequestingHistory_thenRespondIdenticalNotFound() {
      UUID alumnoA = UUID.randomUUID();
      UUID alumnoB = UUID.randomUUID();
      UUID convIdAjena = UUID.randomUUID();
      UUID idInexistente = UUID.randomUUID();

      conversationRepo.save(
          new Conversation(
              new Conversation.Identity(convIdAjena, UUID.randomUUID(), alumnoA, UUID.randomUUID()),
              new Conversation.Details("Privada Alumno A", "ABIERTA", OffsetDateTime.now())));

      Throwable exAjena = catchThrowable(() -> conversationService.messages(convIdAjena, alumnoB));
      Throwable exInexistente = catchThrowable(() -> conversationService.messages(idInexistente, alumnoB));

      assertThat(exAjena).isInstanceOf(ConversationOwnershipException.class);
      assertThat(exInexistente).isInstanceOf(ResourceNotFoundException.class);
      assertThat(exAjena.getMessage())
          .as("Los mensajes de error deben ser idénticos para evitar enumeración")
          .contains("no encontrada", convIdAjena.toString());
      assertThat(exInexistente.getMessage())
          .contains("no encontrada", idInexistente.toString());
      assertThat(exAjena.getMessage().replace(convIdAjena.toString(), "ID"))
          .isEqualTo(exInexistente.getMessage().replace(idInexistente.toString(), "ID"));
    }

    /**
     * Valida la regla de privacidad y contrato HU #4414 (A5):
     * El método Message.paraAlumno() oculta completamente todos los metadatos de auditoría interna
     * (prompt_version, model, latency_ms, trace_id, origen guardarraíl), exponiendo únicamente
     * id, rol, contenido, timestamp y attempt_id.
     */
    @Test
    @DisplayName("GIVEN un mensaje con metadatos de auditoría WHEN se formatea para alumno THEN oculta datos internos")
    void givenMessageWithInternalMetadata_whenMaskedForStudent_thenOmitInternalMetadata() {
      // GIVEN: Un mensaje del tutor con metadatos de telemetría y auditoría interna
      UUID msgId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();
      UUID attemptId = UUID.randomUUID();
      OffsetDateTime now = OffsetDateTime.now();

      Message mensajeConAuditoria =
          new Message(
              new Message.Core(msgId, convId, Message.ROL_TUTOR, "Pensá en la condición de corte de tu bucle.", now),
              new Message.Audit(attemptId, "trace-uuid-abc-123", Message.ORIGEN_MODELO),
              new Message.Execution("gemini-1.5-flash", "system-v1.txt", 1250L, null));

      // WHEN: Se enmascara para la visualización del alumno
      Message paraAlumno = mensajeConAuditoria.paraAlumno();

      // THEN: Los campos pedagógicos se preservan y los campos técnicos quedan nulos
      assertThat(paraAlumno.id()).isEqualTo(msgId);
      assertThat(paraAlumno.conversationId()).isEqualTo(convId);
      assertThat(paraAlumno.rol()).isEqualTo(Message.ROL_TUTOR);
      assertThat(paraAlumno.contenido()).isEqualTo("Pensá en la condición de corte de tu bucle.");
      assertThat(paraAlumno.timestamp()).isEqualTo(now);
      assertThat(paraAlumno.attemptId()).isEqualTo(attemptId);

      // Verificación de campos protegidos
      assertThat(paraAlumno.origen()).isNull();
      assertThat(paraAlumno.modelo()).isNull();
      assertThat(paraAlumno.promptVersion()).isNull();
      assertThat(paraAlumno.latenciaMs()).isNull();
      assertThat(paraAlumno.traceId()).isNull();
      assertThat(paraAlumno.motivoIncidente()).isNull();
    }
  }

  // =========================================================================
  // SECCIÓN 4: CONTINUIDAD DE CONTEXTO E INTERACCIÓN SOCRÁTICA (H01 / H02)
  // =========================================================================

  @Nested
  @DisplayName("Escenario 4: Interacción con el Tutor y continuidad de contexto")
  class TutorInteractionContextScenarios {

    /**
     * Valida que cuando una interacción se envía con un conversacion_id existente,
     * el servicio recupera la conversación previa, adjunta el nuevo mensaje como siguiente
     * turno y carga los turnos previos como contexto en el prompt para el modelo.
     */
    @Test
    @DisplayName("GIVEN un conversacion_id provisto WHEN el alumno consulta THEN reutiliza conversación y añade turnos")
    void givenProvidedConversationId_whenInteracting_thenReuseConversationAndAppendTurns() {
      // GIVEN: Conversación existente con un turno previo ya registrado
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID courseCohortId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();
      UUID attemptId = UUID.randomUUID();

      conversationRepo.save(
          new Conversation(
              new Conversation.Identity(convId, courseCohortId, learnerId, challengeId),
              new Conversation.Details("Sesión de Algoritmos", "ABIERTA", OffsetDateTime.now())));

      messageRepo.save(
          new Message(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "Tengo dudas con factorial", OffsetDateTime.now().minusMinutes(2)));
      messageRepo.save(
          new Message(UUID.randomUUID(), convId, Message.ROL_TUTOR, "¿Probaste con el caso 0?", OffsetDateTime.now().minusMinutes(1)));

      when(modelInvocationService.invokeWithActor(any(), any(), any(), any(), any()))
          .thenReturn(new ModelInvocationResult("Exacto, factorial de 0 es 1. ¿Y para n > 0?", "fake-provider", "gemini-flash", 45, 120));

      TutorInteractionService.Request request =
          new TutorInteractionService.Request(
              new TutorInteractionService.Request.Identity(attemptId, challengeId, courseCohortId, learnerId),
              new TutorInteractionService.Request.Content("Sí, ya vi que factorial(0) da 1.", convId),
              new TutorInteractionService.Request.Safety("medium", null));

      // WHEN: Se ejecuta la interacción
      TutorInteractionService.Response response =
          tutorInteractionService.respond(request, UUID.randomUUID(), callerActor);

      // THEN: La respuesta confirma estado completed, devuelve el mismo conversacion_id y persiste ambos mensajes
      assertThat(response.state()).isEqualTo("completed");
      assertThat(response.conversacionId()).isEqualTo(convId);
      assertThat(response.message()).contains("factorial de 0 es 1");

      List<Message> mensajesActuales = messageRepo.findByConversationId(convId);
      assertThat(mensajesActuales).hasSize(4);
      assertThat(mensajesActuales.get(2).contenido()).isEqualTo("Sí, ya vi que factorial(0) da 1.");
      assertThat(mensajesActuales.get(3).contenido()).contains("factorial de 0 es 1");
    }

    /**
     * Valida que cuando la petición omite conversacion_id (primera interacción según H01 / compatibilidad),
     * el servicio crea una nueva conversación automáticamente y devuelve su UUID en la respuesta.
     */
    @Test
    @DisplayName("GIVEN sin conversacion_id WHEN primera interacción THEN crea conversación y devuelve su ID")
    void givenNoConversationId_whenFirstInteraction_thenAutoCreateConversationAndReturnId() {
      // GIVEN: Petición sin conversacion_id
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID courseCohortId = UUID.randomUUID();
      UUID attemptId = UUID.randomUUID();

      when(modelInvocationService.invokeWithActor(any(), any(), any(), any(), any()))
          .thenReturn(new ModelInvocationResult("¿Qué valor inicial tiene tu acumulador?", "fake-provider", "gemini-flash", 30, 80));

      TutorInteractionService.Request request =
          new TutorInteractionService.Request(
              new TutorInteractionService.Request.Identity(attemptId, challengeId, courseCohortId, learnerId),
              new TutorInteractionService.Request.Content("Mi acumulador da un número extraño.", null),
              new TutorInteractionService.Request.Safety("low", null));

      // WHEN: Se procesa la interacción
      TutorInteractionService.Response response =
          tutorInteractionService.respond(request, UUID.randomUUID(), callerActor);

      // THEN: Se genera una nueva conversación y se devuelve su identificador único
      assertThat(response.state()).isEqualTo("completed");
      assertThat(response.conversacionId()).isNotNull();

      Optional<Conversation> creada = conversationRepo.findById(response.conversacionId());
      assertThat(creada).isPresent();
      assertThat(creada.get().learnerId()).isEqualTo(learnerId);
      assertThat(creada.get().challengeId()).isEqualTo(challengeId);
    }
  }

  // =========================================================================
  // REPOSITORIOS EN MEMORIA PARA AISLAMIENTO DE PRUEBAS
  // =========================================================================

  static class InMemoryConversationRepository implements ConversationRepository {
    private final Map<UUID, Conversation> storage = new ConcurrentHashMap<>();

    @Override
    public Conversation save(Conversation conversation) {
      storage.put(conversation.id(), conversation);
      return conversation;
    }

    @Override
    public Optional<Conversation> findById(UUID id) {
      return Optional.ofNullable(storage.get(id));
    }

    @Override
    public List<Conversation> find(UUID learnerId, UUID courseCohortId, UUID challengeId) {
      return storage.values().stream()
          .filter(c -> learnerId == null || c.learnerId().equals(learnerId))
          .filter(c -> courseCohortId == null || c.courseCohortId().equals(courseCohortId))
          .filter(c -> challengeId == null || (c.challengeId() != null && c.challengeId().equals(challengeId)))
          .sorted(Comparator.comparing(Conversation::createdAt).reversed())
          .toList();
    }

    public List<Conversation> findAll() {
      return new ArrayList<>(storage.values());
    }
  }

  static class InMemoryMessageRepository implements MessageRepository {
    private final List<Message> storage = new ArrayList<>();

    @Override
    public synchronized Message save(Message message) {
      storage.add(message);
      return message;
    }

    @Override
    public synchronized List<Message> findByConversationId(UUID conversationId) {
      return storage.stream()
          .filter(m -> m.conversationId().equals(conversationId))
          .sorted(Comparator.comparing(Message::timestamp))
          .toList();
    }

    @Override
    public synchronized List<Message> findByAttemptId(UUID attemptId) {
      return storage.stream()
          .filter(m -> m.attemptId() != null && m.attemptId().equals(attemptId))
          .sorted(Comparator.comparing(Message::timestamp))
          .toList();
    }
  }
}
