package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

  /** @param body datos de la conversación a crear.
   * @param idempotencyKey clave de idempotencia para evitar duplicados.
   * @return 201 Created con la conversación creada.
   * @throws ResponseStatusException 403 si actúa por otro alumno, 400 si falta learnerId */
  @PostMapping
  public ResponseEntity<Conversation> create(
      @RequestBody CreateRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorization.requireLearner(body.learnerId());
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : body.learnerId();
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "learnerId es obligatorio");
    }
    Conversation conversation =
        service.create(
            new ConversationService.CreateRequest(
                new ConversationIdentity(body.courseCohortId(), effectiveLearnerId, body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor));
    return ResponseEntity.status(HttpStatus.CREATED).body(conversation);
  }

  /** @param learnerId alumno a filtrar, o {@code null} para el delegado
   * @param courseCohortId cohorte a filtrar, o {@code null}
   * @param challengeId desafío a filtrar, o {@code null}
   * @return conversaciones que cumplen el filtro
   * @throws ResponseStatusException 403 si actúa por otro alumno, 400 si falta learnerId */
  @GetMapping
  public List<Conversation> list(
      @RequestParam(required = false) UUID learnerId,
      @RequestParam(required = false) UUID courseCohortId,
      @RequestParam(required = false) UUID challengeId) {
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId = actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "learnerId es obligatorio");
    }
    return service.list(effectiveLearnerId, courseCohortId, challengeId);
  }

  /** Lista los mensajes de una conversación.
   * @param id conversación a consultar.
   * @param learnerId alumno solicitante, o {@code null} para el delegado
   * @return mensajes de la conversación.
   * @throws ResponseStatusException 403 si actúa por otro alumno, 400 si falta learnerId */
  @GetMapping("/{id}/messages")
  public List<Message> messages(
      @PathVariable UUID id,
      @RequestParam(required = false) UUID learnerId) {
    org.springframework.security.core.Authentication auth =
        org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    boolean isTeacher =
        auth != null
            && (auth.getAuthorities().stream().anyMatch(a -> isTeacherRole(a.getAuthority()))
                || (ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport.detailsOf(auth)
                            .userRoles()
                        != null
                    && ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport
                        .detailsOf(auth).userRoles().stream().anyMatch(this::isTeacherRole)));
    if (isTeacher && learnerId == null) {
      authorization.require();
      return service.messages(id, null);
    }
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId = actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "learnerId es obligatorio");
    }
    return service.messages(id, effectiveLearnerId);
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

  /** Agrega un mensaje a una conversación existente.
   * @param id conversación a la que se agrega el mensaje.
   * @param body contenido del mensaje y alumno opcional.
   * @param learnerId alumno solicitante alternativo por query param.
   * @param idempotencyKey clave de idempotencia para evitar duplicados
   * @return 201 Created con el mensaje agregado.
   * @throws ResponseStatusException 403 si actúa por otro alumno, 400 si falta learnerId */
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
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "learnerId es obligatorio");
    }
    Message message =
        service.appendMessage(id, effectiveLearnerId, body.contenido(), idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(message);
  }

  /** Espejo de `CreateConversationRequest` del contrato v1.
   * @param courseCohortId cohorte del curso a la que pertenece la conversación.
   * @param learnerId alumno propietario, o {@code null} para usar el delegado
   * @param challengeId desafío asociado a la conversación.
   * @param titulo título de la conversación. */
  public record CreateRequest(
      UUID courseCohortId, UUID learnerId, UUID challengeId, String titulo) { }

  /** @param contenido texto del mensaje a agregar.
   * @param learnerId alumno que envía el mensaje, o {@code null} para usar el query param o delegado. */
  public record AppendMessageRequest(String contenido, UUID learnerId) {
    /** Constructor de compatibilidad con solo contenido.
     * @param texto texto del mensaje. */
    public AppendMessageRequest(String texto) {
      this(texto, null);
    }
  }
}
