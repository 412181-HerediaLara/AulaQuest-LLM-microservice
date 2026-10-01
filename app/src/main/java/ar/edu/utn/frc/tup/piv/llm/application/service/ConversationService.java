package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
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
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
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

  /** Repositorio de conversaciones. */
  private final ConversationRepository conversations;
  /** Repositorio de mensajes de una conversación. */
  private final MessageRepository messageRepository;
  /** Repositorio de idempotencia, para no duplicar conversaciones/mensajes en
   * reintentos. */
  private final IdempotencyRepository idempotency;
  /** Registro de auditoría de la creación de conversaciones. */
  private final AuditRepository audit;
  /** Mapper Jackson usado para persistir/leer el payload idempotente. */
  private final ObjectMapper mapper;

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

  /** @param conversationsParam repositorio de conversaciones
   * @param messagesParam repositorio de mensajes
   * @param idempotencyParam repositorio de idempotencia
   * @param auditParam registro de auditoría
   * @param mapperParam mapper Jackson para el payload idempotente */
  public ConversationService(
      ConversationRepository conversationsParam,
      MessageRepository messagesParam,
      IdempotencyRepository idempotencyParam,
      AuditRepository auditParam,
      ObjectMapper mapperParam) {
    this.conversations = conversationsParam;
    this.messageRepository = messagesParam;
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.mapper = mapperParam;
  }

  /** @param request datos de la conversación y del solicitante
   * @return conversación creada */
  public Conversation create(CreateRequest request) {
    ConversationIdentity identity = request.identity();
    UUID courseCohortId = identity.courseCohortId();
    UUID learnerId = identity.learnerId();
    UUID challengeId = identity.challengeId();
    String titulo = request.titulo();
    UUID idempotencyKey = request.idempotencyKey();
    CallerIdentity actor = request.actor();
    if (courseCohortId == null || learnerId == null) {
      throw new IllegalArgumentException("courseCohortId y learnerId son obligatorios");
    }

    String hash = hash(courseCohortId, learnerId, challengeId, titulo);
    var replay = idempotency.replay(OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return parse(replay.get());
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
    return conversation;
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
    if (contenido == null || contenido.isBlank()) {
      throw new IllegalArgumentException("El contenido del mensaje no puede estar vacío");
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
    // Crear el mensaje valida que la conversación siga abierta. Va antes de
    // reservar la Idempotency-Key: si fallara después, la clave quedaría
    // reservada y cada reintento daría 409.
    Message mensaje = conversation.crearMensajeAlumno(contenido.trim());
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

  /** @param conversationId id de la conversación
   * @param requestingLearnerId alumno que envía, para validar propiedad
   * @param contenido contenido del mensaje
   * @return el mensaje guardado, sin aplicar idempotencia */
  public Message appendMessage(UUID conversationId, UUID requestingLearnerId, String contenido) {
    return appendMessage(conversationId, requestingLearnerId, contenido, null, null);
  }

  /** @param conversationId id de la conversación
   * @param requestingLearnerId alumno que consulta, para validar propiedad
   * @return mensajes de la conversación
   * @throws ResourceNotFoundException si la conversación no existe
   * @throws ConversationOwnershipException si el usuario no es dueño ni docente del curso */
  public List<Message> messages(UUID conversationId, UUID requestingLearnerId) {
    return messages(conversationId, requestingLearnerId, java.util.Set.of(), false);
  }

  /** @param conversationId id de la conversación
   * @param requesterId usuario que consulta
   * @param teacherCourseIds cursos asignados al docente
   * @param isTeacher bandera si el usuario tiene rol docente
   * @return mensajes de la conversación
   * @throws ResourceNotFoundException si la conversación no existe
   * @throws ConversationOwnershipException si el usuario no es dueño ni docente del curso */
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
    if (requesterId != null
        && conversation.learnerId() != null
        && conversation.learnerId().equals(requesterId)) {
      return messageRepository.findByConversationId(conversationId);
    }
    if (isTeacher
        && conversation.courseCohortId() != null
        && teacherCourseIds != null
        && teacherCourseIds.contains(conversation.courseCohortId().toString())) {
      return messageRepository.findByConversationId(conversationId);
    }
    if (isAuthorizedTeacher(conversation)) {
      return messageRepository.findByConversationId(conversationId);
    }
    throw new ConversationOwnershipException(conversationId);
  }

  private boolean isAuthorizedTeacher(Conversation conversation) {
    if (conversation == null || conversation.courseCohortId() == null) {
      return false;
    }
    org.springframework.security.core.Authentication auth =
        org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      return false;
    }
    var details =
        ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport.detailsOf(auth);
    boolean hasTeacherRole =
        auth.getAuthorities().stream().anyMatch(a -> isTeacherRole(a.getAuthority()))
            || (details.userRoles() != null
                && details.userRoles().stream().anyMatch(this::isTeacherRole));
    if (!hasTeacherRole) {
      return false;
    }
    String courseIdStr = conversation.courseCohortId().toString();
    return details.teacherCourseIds() != null && details.teacherCourseIds().contains(courseIdStr);
  }

  private boolean isTeacherRole(String role) {
    if (role == null) {
      return false;
    }
    String normalized = role.toUpperCase(java.util.Locale.ROOT).trim();
    return "TEACHER".equals(normalized)
        || "DOCENTE".equals(normalized)
        || "PROFESSOR".equals(normalized)
        || "ROLE_TEACHER".equals(normalized)
        || "ROLE_DOCENTE".equals(normalized)
        || "ROLE_PROFESSOR".equals(normalized);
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
