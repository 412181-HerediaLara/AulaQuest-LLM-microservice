package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** `POST/GET /api/llm/tutor/conversations` y `GET /{id}/messages` —
 * `docs/contracts/llm-service-v1.openapi.yaml`. El CRUD que
 * `docs/estado-implementacion/ep-05/interactions.md` había descartado
 * explícitamente; esa decisión se revisó, ver
 * `docs/estado-implementacion/ep-05/conversations.md`. Reusa {@link
 * TutorGatewayAuthorization}: son el mismo scope M2M que el tutor (EP-05). */
@RestController
@RequestMapping("${app.api.private-path}/tutor/conversations")
public class ConversationController {
  /** Mensaje de validación cuando falta el identificador de alumno. */
  private static final String LEARNER_ID_REQUIRED = "learnerId es obligatorio";

  /** Orquesta la creación, listado y mensajería de conversaciones del tutor. */
  private final ConversationService service;

  /** Resuelve la identidad M2M/delegada del llamador para el scope. */
  private final TutorGatewayAuthorization authorization;

  /** @param serviceParam servicio de conversaciones del tutor.
   * @param authorizationParam resolución de identidad del llamador. */
  public ConversationController(
      ConversationService serviceParam, TutorGatewayAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** Crea una nueva conversación para un alumno.
   * @param body datos de la conversación
   * @param idempotencyKey clave de idempotencia
   * @return 201 Created con la conversación */
  @PostMapping
  public ResponseEntity<Conversation> create(
      @RequestBody CreateRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorization.requireLearner(body.learnerId());
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : body.learnerId();
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LEARNER_ID_REQUIRED);
    }
    Conversation conversation =
        service.create(
            new ConversationService.CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), effectiveLearnerId, body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor));
    return ResponseEntity.status(HttpStatus.CREATED).body(conversation);
  }

  /** Lista conversaciones de un alumno con filtros opcionales.
   * @param learnerId alumno a filtrar
   * @param courseCohortId cohorte a filtrar
   * @param challengeId desafío a filtrar
   * @return conversaciones filtradas */
  @GetMapping
  public List<Conversation> list(
      @RequestParam(required = false) UUID learnerId,
      @RequestParam(required = false) UUID courseCohortId,
      @RequestParam(required = false) UUID challengeId) {
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LEARNER_ID_REQUIRED);
    }
    return service.list(effectiveLearnerId, courseCohortId, challengeId);
  }

  /** Lista los mensajes de una conversación.
   * @param id conversación a consultar
   * @param learnerId alumno solicitante
   * @return mensajes de la conversación */
  @GetMapping("/{id}/messages")
  public List<Message> messages(
      @PathVariable UUID id,
      @RequestParam(required = false) UUID learnerId) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    var details = GatewayIdentitySupport.detailsOf(auth);
    boolean isTeacher =
        auth != null
            && (auth.getAuthorities().stream()
                    .anyMatch(a -> GatewayIdentitySupport.isTeacherRole(a.getAuthority()))
                || (details.userRoles() != null
                    && details.userRoles().stream()
                        .anyMatch(GatewayIdentitySupport::isTeacherRole)));
    Set<String> teacherCourseIds =
        details != null && details.teacherCourseIds() != null
            ? details.teacherCourseIds()
            : Set.of();
    if (isTeacher && learnerId == null) {
      authorization.require();
      return service.messages(id, null, teacherCourseIds, true);
    }
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LEARNER_ID_REQUIRED);
    }
    if (isTeacher) {
      return service.messages(id, effectiveLearnerId, teacherCourseIds, true);
    }
    return service.messages(id, effectiveLearnerId).stream()
        .map(Message::paraAlumno)
        .toList();
  }

  /** Agrega un mensaje a una conversación existente.
   * @param id conversación destino
   * @param body contenido del mensaje
   * @param learnerId alumno solicitante
   * @param idempotencyKey clave de idempotencia
   * @return 201 Created con el mensaje */
  @PostMapping("/{id}/messages")
  public ResponseEntity<Message> appendMessage(
      @PathVariable UUID id,
      @RequestBody AppendMessageRequest body,
      @RequestParam(required = false) UUID learnerId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey) {
    UUID targetLearnerId = learnerId != null ? learnerId : body.learnerId();
    var actor = authorization.requireLearner(targetLearnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : targetLearnerId;
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LEARNER_ID_REQUIRED);
    }
    Message message =
        body.attemptId() != null
            ? service.appendMessage(
                id,
                effectiveLearnerId,
                body.contenido(),
                new ConversationService.AppendContext(idempotencyKey, actor, body.attemptId()))
            : service.appendMessage(
                id,
                effectiveLearnerId,
                body.contenido(),
                idempotencyKey,
                actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(message);
  }

  /** Espejo de `CreateConversationRequest` del contrato v1.
   * @param courseCohortId cohorte del curso
   * @param learnerId alumno propietario
   * @param challengeId desafío asociado
   * @param titulo título de la conversación */
  public record CreateRequest(
      UUID courseCohortId, UUID learnerId, UUID challengeId, String titulo) { }

  /** @param contenido texto del mensaje
   * @param learnerId alumno que envía el mensaje
   * @param attemptId intento asociado */
  public record AppendMessageRequest(String contenido, UUID learnerId, UUID attemptId) {
    /** Constructor de compatibilidad con solo contenido.
     * @param texto texto del mensaje */
    public AppendMessageRequest(String texto) {
      this(texto, null, null);
    }

    /** Constructor de compatibilidad con contenido y alumno.
     * @param texto texto del mensaje
     * @param alumnoId alumno */
    public AppendMessageRequest(String texto, UUID alumnoId) {
      this(texto, alumnoId, null);
    }
  }
}
