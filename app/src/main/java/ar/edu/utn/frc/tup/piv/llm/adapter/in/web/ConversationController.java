package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con la conversación creada.
   * @throws ResponseStatusException 403 si actúa por otro alumno */
  @PostMapping
  public ResponseEntity<Conversation> create(
      @RequestBody CreateRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : body.learnerId();
    if (body.learnerId() != null
        && actor.delegatedUserId() != null
        && !body.learnerId().equals(actor.delegatedUserId())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "No puede crear conversaciones para otro alumno");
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
   * @param headers cabeceras HTTP con la identidad del llamador
   * @return conversaciones que cumplen el filtro
   * @throws ResponseStatusException 403 si actúa por otro alumno */
  @GetMapping
  public List<Conversation> list(
      @RequestParam(required = false) UUID learnerId,
      @RequestParam(required = false) UUID courseCohortId,
      @RequestParam(required = false) UUID challengeId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    UUID effectiveLearnerId = learnerId != null ? learnerId : actor.delegatedUserId();
    if (learnerId != null
        && actor.delegatedUserId() != null
        && !learnerId.equals(actor.delegatedUserId())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "No puede consultar conversaciones de otro alumno");
    }
    return service.list(effectiveLearnerId, courseCohortId, challengeId);
  }

  /** Lista los mensajes de una conversación.
   * @param id conversación a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return mensajes de la conversación. */
  @GetMapping("/{id}/messages")
  public List<Message> messages(@PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    return service.messages(id, actor.delegatedUserId());
  }

  /** Agrega un mensaje a una conversación existente.
   * @param id conversación a la que se agrega el mensaje.
   * @param body contenido del mensaje.
   * @param idempotencyKey clave de idempotencia para evitar duplicados
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el mensaje agregado. */
  @PostMapping("/{id}/messages")
  public ResponseEntity<Message> appendMessage(
      @PathVariable UUID id,
      @RequestBody AppendMessageRequest body,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    Message message =
        service.appendMessage(id, actor.delegatedUserId(), body.contenido(), idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(message);
  }

  /** Espejo de `CreateConversationRequest` del contrato v1.
   * @param courseCohortId cohorte del curso a la que pertenece la conversación.
   * @param learnerId alumno propietario, o {@code null} para usar el delegado
   * @param challengeId desafío asociado a la conversación.
   * @param titulo título de la conversación. */
  public record CreateRequest(
      UUID courseCohortId, UUID learnerId, UUID challengeId, String titulo) { }

  /** @param contenido texto del mensaje a agregar. */
  public record AppendMessageRequest(String contenido) { }
}
