package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Caso de uso de `POST/GET /api/llm/tutor/conversations` y `GET
 * /api/llm/tutor/conversations/{id}/messages` — el CRUD de conversaciones que
 * `docs/estado-implementacion/ep-05/interactions.md` había descartado y ahora
 * se revisita (ver `docs/estado-implementacion/ep-05/conversations.md`). {@link
 * TutorInteractionService} resuelve conversaciones por su cuenta al responder
 * una interacción; este servicio es el que expone el historial navegable. */
@Service
public class ConversationService {
  /** Nombre de operación usado para idempotencia y auditoría de la creación. */
  private static final String OPERATION = "tutor.conversation.create";
  /** Bienvenidas que no se pudieron armar, sin datos del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(ConversationService.class);

  /** Repositorio de conversaciones. */
  private final ConversationRepository conversations;
  /** Repositorio de mensajes de una conversación. */
  private final MessageRepository messageRepository;
  /** Repositorio de idempotencia, para no duplicar conversaciones/mensajes en
   * reintentos. */
  private final VerificationIdempotencyPort idempotency;
  /** Registro de auditoría de la creación de conversaciones. */
  private final AuditLoggingPort audit;
  /** Mapper Jackson usado para persistir/leer el payload idempotente. */
  private final ObjectMapper mapper;
  /** Validador de permisos de acceso sobre conversaciones. */
  private final ConversationAccessPolicy accessPolicy;
  /** Primer mensaje del tutor con el material del curso, o {@code null}. */
  private TutorWelcome welcome;

  /** @param courseCohortId cohorte propietaria
   * @param learnerId alumno solicitante
   * @param challengeId desafío opcional */
  public record ConversationIdentity(
      UUID courseCohortId, UUID learnerId, UUID challengeId) { }

  /** @param identity identidad de la conversación
   * @param titulo título solicitado
   * @param idempotencyKey clave de idempotencia
   * @param actor identidad solicitante */
  public record CreateRequest(
      ConversationIdentity identity, String titulo, UUID idempotencyKey, CallerIdentity actor) { }

  /** @param conversation conversación creada, o la original si se repitió la clave
   * @param welcome primer mensaje del tutor, o {@code null} si no hay bienvenida */
  public record Opened(Conversation conversation, Message welcome) { }

  /** @param conversation conversación creada o recuperada
   * @param replayed si la clave ya se había usado y se devolvió la original */
  private record Created(Conversation conversation, boolean replayed) { }

  /** @param conversationsParam repositorio de conversaciones
   * @param messagesParam repositorio de mensajes
   * @param idempotencyParam repositorio de idempotencia
   * @param auditParam registro de auditoría
   * @param mapperParam mapper Jackson para el payload idempotente
   * @param accessPolicyParam política de acceso a conversaciones */
  @Autowired
  public ConversationService(
      ConversationRepository conversationsParam,
      MessageRepository messagesParam,
      VerificationIdempotencyPort idempotencyParam,
      AuditLoggingPort auditParam,
      ObjectMapper mapperParam,
      ConversationAccessPolicy accessPolicyParam) {
    this.conversations = conversationsParam;
    this.messageRepository = messagesParam;
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.mapper = mapperParam;
    this.accessPolicy =
        accessPolicyParam != null ? accessPolicyParam : new ConversationAccessPolicy();
  }

  /** @param welcomeParam primer mensaje del tutor; sin él, no hay bienvenida */
  @Autowired(required = false)
  public void setWelcome(TutorWelcome welcomeParam) {
    this.welcome = welcomeParam;
  }

  /** Constructor de compatibilidad para pruebas.
   * @param conversationsParam repositorio de conversaciones
   * @param messagesParam repositorio de mensajes
   * @param idempotencyParam repositorio de idempotencia
   * @param auditParam registro de auditoría
   * @param mapperParam mapper Jackson */
  public ConversationService(
      ConversationRepository conversationsParam,
      MessageRepository messagesParam,
      VerificationIdempotencyPort idempotencyParam,
      AuditLoggingPort auditParam,
      ObjectMapper mapperParam) {
    this(
        conversationsParam,
        messagesParam,
        idempotencyParam,
        auditParam,
        mapperParam,
        new ConversationAccessPolicy());
  }

  /** @param request datos de la conversación y del solicitante
   * @return conversación creada */
  public Conversation create(CreateRequest request) {
    return createOnce(request).conversation();
  }

  /** Crea la conversación y su primer mensaje del tutor, que saluda y lista el
   * material del curso. Con la misma Idempotency-Key devuelve la conversación
   * original y su bienvenida ya guardada, sin crear otra.
   * @param request datos de la conversación y del solicitante
   * @param language idioma de la plataforma ("es", "en" o "pt")
   * @return la conversación y su bienvenida */
  public Opened open(CreateRequest request, String language) {
    Created created = createOnce(request);
    Conversation conversation = created.conversation();
    if (welcome == null) {
      return new Opened(conversation, null);
    }
    if (created.replayed()) {
      return new Opened(conversation, savedWelcome(conversation.id()));
    }
    String traceId = request.actor() != null ? request.actor().traceId() : null;
    // La conversación ya quedó creada: si falla la bienvenida, se responde sin ella.
    try {
      String text = welcome.message(conversation.courseCohortId(), language);
      // Sin texto: el curso tiene la IA apagada y el tutor no va a responder.
      if (text == null) {
        return new Opened(conversation, null);
      }
      Message greeting =
          Message.deTutor(
              conversation.id(),
              text,
              null,
              new Message.AuditMetadata(null, traceId, null, null, null, null));
      return new Opened(conversation, messageRepository.save(greeting));
    } catch (RuntimeException failure) {
      LOG.warn("Tutor: conversación {} creada sin bienvenida", conversation.id(), failure);
      return new Opened(conversation, null);
    }
  }

  // La bienvenida es el primer mensaje del tutor sin origen: no salió del modelo,
  // de un guardarraíl ni de las reglas.
  private Message savedWelcome(UUID conversationId) {
    return messageRepository.findByConversationId(conversationId).stream()
        .filter(message -> Message.ROL_TUTOR.equals(message.rol()) && message.origen() == null)
        .findFirst()
        .orElse(null);
  }

  private Created createOnce(CreateRequest request) {
    ConversationIdentity identity = request.identity();
    UUID courseCohortId = identity.courseCohortId();
    UUID learnerId = identity.learnerId();
    UUID challengeId = identity.challengeId();
    String titulo = request.titulo();
    UUID idempotencyKey = request.idempotencyKey();
    CallerIdentity actor = request.actor();
    if (courseCohortId == null || learnerId == null) {
      throw missingIdentifiers(courseCohortId, learnerId);
    }

    String hash = hash(courseCohortId, learnerId, challengeId, titulo);
    var replay = idempotency.replay(OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return new Created(parse(replay.get()), true);
    }

    Conversation conversation =
        conversations.save(Conversation.nueva(courseCohortId, learnerId, challengeId, titulo));
    audit.record(
        OPERATION,
        "conversation",
        conversation.id(),
        actor,
        "{\"courseCohortId\":\"" + courseCohortId + "\",\"learnerId\":\"" + learnerId + "\"}");
    idempotency.complete(
        OPERATION, actor, idempotencyKey, conversation.id(), mapper.valueToTree(conversation));
    return new Created(conversation, false);
  }

  private static CodedException missingIdentifiers(UUID courseCohortId, UUID learnerId) {
    List<Map<String, Object>> missing = new ArrayList<>();
    if (courseCohortId == null) {
      missing.add(CatalogCodes.fieldError(
          "course_cohort_id", CatalogCodes.VALIDATION_REQUIRED, Map.of()));
    }
    if (learnerId == null) {
      missing.add(CatalogCodes.fieldError(
          "learner_id", CatalogCodes.VALIDATION_REQUIRED, Map.of()));
    }
    return CatalogCodes.unprocessable("courseCohortId y learnerId son obligatorios", missing);
  }

  /** @param learnerId alumno dueño de las conversaciones
   * @param courseCohortId filtro opcional por curso/cohorte
   * @param challengeId filtro opcional por desafío
   * @return conversaciones del alumno que cumplen los filtros indicados
   * @throws IllegalArgumentException si falta {@code learnerId} */
  public List<Conversation> list(UUID learnerId, UUID courseCohortId, UUID challengeId) {
    if (learnerId == null) {
      throw new IllegalArgumentException("learnerId es obligatorio");
    }
    return conversations.find(learnerId, courseCohortId, challengeId);
  }

  /** @param learnerId alumno dueño de las conversaciones
   * @param courseCohortId filtro opcional por curso/cohorte
   * @return conversaciones del alumno en ese curso/cohorte, cualquier desafío */
  public List<Conversation> list(UUID learnerId, UUID courseCohortId) {
    return list(learnerId, courseCohortId, null);
  }

  /** Contexto opcional para agregar un mensaje.
   * @param idempotencyKey clave de idempotencia
   * @param actor identidad solicitante
   * @param attemptId intento asociado */
  public record AppendContext(UUID idempotencyKey, CallerIdentity actor, UUID attemptId) {
    /** Constructor de compatibilidad sin intento.
     * @param key clave
     * @param caller identidad */
    public AppendContext(UUID key, CallerIdentity caller) {
      this(key, caller, null);
    }
  }

  /** @param conversationId conversación destino
   * @param requestingLearnerId alumno solicitante
   * @param contenido texto del mensaje
   * @param context contexto opcional
   * @return mensaje creado */
  public Message appendMessage(
      UUID conversationId,
      UUID requestingLearnerId,
      String contenido,
      AppendContext context) {
    if (contenido == null || contenido.isBlank()) {
      throw CatalogCodes.unprocessable("El contenido del mensaje no puede estar vacío",
          "contenido", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    Conversation conversation =
        conversations
            .findById(conversationId)
            .orElseThrow(
                () ->
                    new ResourceNotFoundException("Conversación no encontrada: " + conversationId));
    if (requestingLearnerId != null && !conversation.learnerId().equals(requestingLearnerId)) {
      throw new ConversationOwnershipException(conversationId);
    }
    if (!conversation.isAbierta()) {
      throw new CodedException(CatalogCodes.LLM_CONVERSATION_CLOSED,
          "No se pueden agregar mensajes a una conversación cerrada");
    }
    CallerIdentity actor = context != null ? context.actor() : null;
    UUID attemptId = context != null ? context.attemptId() : null;
    UUID idempotencyKey = context != null ? context.idempotencyKey() : null;
    String traceId = actor != null ? actor.traceId() : null;
    // Validar que la conversación siga abierta va antes de reservar la
    // Idempotency-Key: si fallara después, la clave quedaría reservada y cada
    // reintento daría 409.
    Message mensaje = conversation.crearMensajeAlumno(contenido.trim(), attemptId, traceId);
    if (idempotencyKey != null && actor != null) {
      String hash = hashMessage(conversationId, contenido);
      var replay = idempotency.replay("tutor.conversation.message", actor, idempotencyKey, hash);
      if (replay.isPresent()) {
        return parseMessage(replay.get());
      }
      Message saved = messageRepository.save(mensaje);
      idempotency.complete(
          "tutor.conversation.message",
          actor,
          idempotencyKey,
          saved.id(),
          mapper.valueToTree(saved));
      return saved;
    }
    return messageRepository.save(mensaje);
  }

  /** @param conversationId conversación destino
   * @param requestingLearnerId alumno solicitante
   * @param contenido texto del mensaje
   * @param idempotencyKey clave de idempotencia
   * @param actor identidad solicitante
   * @return mensaje creado */
  public Message appendMessage(
      UUID conversationId,
      UUID requestingLearnerId,
      String contenido,
      UUID idempotencyKey,
      CallerIdentity actor) {
    return appendMessage(
        conversationId, requestingLearnerId, contenido, new AppendContext(idempotencyKey, actor));
  }

  /** @param conversationId id de la conversación
   * @param requestingLearnerId alumno que envía, para validar propiedad
   * @param contenido contenido del mensaje
   * @return el mensaje guardado, sin aplicar idempotencia */
  public Message appendMessage(UUID conversationId, UUID requestingLearnerId, String contenido) {
    return appendMessage(conversationId, requestingLearnerId, contenido, null, null);
  }

  /** Obtiene mensajes para un alumno solicitante.
   * @param conversationId id de la conversación
   * @param requestingLearnerId alumno solicitante
   * @return mensajes de la conversación */
  public List<Message> messages(UUID conversationId, UUID requestingLearnerId) {
    return messages(conversationId, requestingLearnerId, java.util.Set.of(), false);
  }

  /** Obtiene mensajes validando permisos de alumno o docente.
   * @param conversationId id de la conversación
   * @param requesterId usuario que consulta
   * @param teacherCourseIds cursos asignados al docente
   * @param isTeacher bandera si el usuario tiene rol docente
   * @return mensajes de la conversación */
  public List<Message> messages(
      UUID conversationId,
      UUID requesterId,
      java.util.Set<String> teacherCourseIds,
      boolean isTeacher) {
    Conversation conversation =
        conversations
            .findById(conversationId)
            .orElseThrow(
                () ->
                    new ResourceNotFoundException("Conversación no encontrada: " + conversationId));
    accessPolicy.assertCanAccess(
        conversation, conversationId, requesterId, teacherCourseIds, isTeacher);
    return messageRepository.findByConversationId(conversationId);
  }

  /** @param conversationId id de la conversación
   * @return mensajes de la conversación, sin validar propiedad */
  public List<Message> messages(UUID conversationId) {
    return messages(conversationId, null);
  }

  private Conversation parse(JsonNode node) {
    try {
      return mapper.treeToValue(node, Conversation.class);
    } catch (Exception exception) {
      throw new IllegalStateException(
          "No se pudo leer la respuesta idempotente de la conversación", exception);
    }
  }

  private String hash(UUID courseCohortId, UUID learnerId, UUID challengeId, String titulo) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      String canonical = courseCohortId + "|" + learnerId + "|" + challengeId + "|" + titulo;
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private Message parseMessage(JsonNode node) {
    try {
      return mapper.treeToValue(node, Message.class);
    } catch (Exception exception) {
      throw new IllegalStateException(
          "No se pudo leer la respuesta idempotente del mensaje", exception);
    }
  }

  private String hashMessage(UUID conversationId, String contenido) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      String canonical = conversationId + "|" + (contenido != null ? contenido.trim() : "");
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
