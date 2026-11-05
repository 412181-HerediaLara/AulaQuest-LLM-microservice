package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.ConversationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.MessageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService.ConversationIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.annotation.JsonProperty;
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

/** `POST/GET /api/llm/tutor/conversations` y `GET /{id}/messages` —
 * `docs/contracts/llm-service-v1.openapi.yaml`. El CRUD que
 * `docs/estado-implementacion/ep-05/interactions.md` había descartado
 * explícitamente; esa decisión se revisó, ver
 * `docs/estado-implementacion/ep-05/conversations.md`. Reusa {@link
 * TutorGatewayAuthorization}: son el mismo scope M2M que el tutor (EP-05). */
@RestController
@RequestMapping("${app.api.private-path}/tutor/conversations")
public class ConversationController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.tutor.interact";

  /** Mensaje de validación cuando falta el identificador de alumno. */
  private static final String LEARNER_ID_REQUIRED = "learnerId es obligatorio";

  /** Nombre de cable del parámetro/atributo {@code learner_id}. */
  private static final String LEARNER_ID_PARAM = "learner_id";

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

  /** Crea una nueva conversación para un alumno, con la bienvenida del tutor.
   * @param body datos de la conversación
   * @param idempotencyKey clave de idempotencia
   * @param acceptLanguage idioma de la plataforma, para la bienvenida
   * @return 201 Created con la conversación y su {@code welcome_message} */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<ConversationResponse> create(
      @RequestBody CreateRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    var actor = authorization.requireLearner(body.learnerId());
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : body.learnerId();
    if (effectiveLearnerId == null) {
      throw learnerIdRequired();
    }
    var opened =
        service.open(
            new ConversationService.CreateRequest(
                new ConversationIdentity(
                    body.courseCohortId(), effectiveLearnerId, body.challengeId()),
                body.titulo(),
                idempotencyKey,
                actor,
                body.courseSectionId()),
            TutorInteractionController.normalizeLanguage(acceptLanguage));
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ConversationResponse.from(opened.conversation()).withWelcome(opened.welcome()));
  }

  /** Lista conversaciones de un alumno con filtros opcionales.
   * @param learnerId alumno a filtrar
   * @param courseCohortId cohorte a filtrar
   * @param challengeId desafío a filtrar
   * @return conversaciones filtradas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public List<ConversationResponse> list(
      @RequestParam(name = LEARNER_ID_PARAM, required = false) UUID learnerId,
      @RequestParam(name = "course_cohort_id", required = false) UUID courseCohortId,
      @RequestParam(name = "challenge_id", required = false) UUID challengeId) {
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw learnerIdRequired();
    }
    return ConversationResponse.from(service.list(effectiveLearnerId, courseCohortId, challengeId));
  }

  /** Lista los mensajes de una conversación.
   * @param id conversación a consultar
   * @param learnerId alumno solicitante
   * @return mensajes de la conversación */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{id}/messages")
  public List<MessageResponse> messages(
      @PathVariable UUID id,
      @RequestParam(name = LEARNER_ID_PARAM, required = false) UUID learnerId) {
    // El acceso docente lo confirma Cursos para la cohorte de la conversación;
    // X-Teacher-Course-Ids lo manda el cliente y no autoriza nada (LLM-003).
    boolean isTeacher = authorization.isTeacher();
    if (isTeacher && learnerId == null) {
      return MessageResponse.from(service.messages(id, null, authorization.require()));
    }
    var actor = authorization.requireLearner(learnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : learnerId;
    if (effectiveLearnerId == null) {
      throw learnerIdRequired();
    }
    if (isTeacher) {
      return MessageResponse.from(service.messages(id, effectiveLearnerId, actor));
    }
    return MessageResponse.from(
        service.messages(id, effectiveLearnerId).stream().map(Message::paraAlumno).toList());
  }

  /** Agrega un mensaje a una conversación existente.
   * @param id conversación destino
   * @param body contenido del mensaje
   * @param learnerId alumno solicitante
   * @param idempotencyKey clave de idempotencia
   * @return 201 Created con el mensaje */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{id}/messages")
  public ResponseEntity<MessageResponse> appendMessage(
      @PathVariable UUID id,
      @RequestBody AppendMessageRequest body,
      @RequestParam(name = LEARNER_ID_PARAM, required = false) UUID learnerId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey) {
    UUID targetLearnerId = learnerId != null ? learnerId : body.learnerId();
    var actor = authorization.requireLearner(targetLearnerId);
    UUID effectiveLearnerId =
        actor.delegatedUserId() != null ? actor.delegatedUserId() : targetLearnerId;
    if (effectiveLearnerId == null) {
      throw learnerIdRequired();
    }
    Message message =
        service.appendMessage(
            id,
            effectiveLearnerId,
            body.contenido(),
            new ConversationService.AppendContext(idempotencyKey, actor, body.attemptId()));
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(MessageResponse.from(message.paraAlumno()));
  }

  /** Espejo de `CreateConversationRequest` del contrato v1.
   * @param courseCohortId cohorte del curso
   * @param learnerId alumno propietario
   * @param challengeId desafío asociado
   * @param titulo título de la conversación
   * @param courseSectionId sección de Cursos del desafío, o {@code null} */
  public record CreateRequest(
      @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty(LEARNER_ID_PARAM) UUID learnerId,
      @JsonProperty("challenge_id") UUID challengeId,
      String titulo,
      @JsonProperty("course_section_id") UUID courseSectionId) {
    /** Sin sección.
     * @param cohortParam cohorte
     * @param learnerParam alumno
     * @param challengeParam desafío
     * @param tituloParam título */
    public CreateRequest(UUID cohortParam, UUID learnerParam, UUID challengeParam, String tituloParam) {
      this(cohortParam, learnerParam, challengeParam, tituloParam, null);
    }
  }

  /** @param contenido texto del mensaje
   * @param learnerId alumno que envía el mensaje
   * @param attemptId intento asociado */
  public record AppendMessageRequest(
      String contenido,
      @JsonProperty(LEARNER_ID_PARAM) UUID learnerId,
      @JsonProperty("attempt_id") UUID attemptId) {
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

  private static CodedException learnerIdRequired() {
    return ProblemDetailsFactory.requiredField(LEARNER_ID_REQUIRED, "learnerId");
  }
}
