package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.TutorInteractionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.HintStep;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** `POST /api/llm/tutor/interactions` del contrato. Cierra el hueco que
 * `CORRECCIONES-SUGERIDAS.md` ítem 14 señalaba: EP-05 no tenía controller.
 * La variante SSE (`/interactions/stream`) no está implementada: hasta
 * entonces el contrato ejecutable es solo este endpoint síncrono. */
@SuppressWarnings("PMD.CommentSize")
@RestController
@RequestMapping("${app.api.private-path}/tutor")
public class TutorInteractionController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.tutor.interact";

  /**
   * Valores válidos de {@code riskLevel} en la petición.
   */
  private static final List<String> RISK_LEVEL_NAMES = List.of("high", "medium", "low");
  /**
   * Los mismos valores, para consultar pertenencia.
   */
  private static final Set<String> RISK_LEVELS = Set.copyOf(RISK_LEVEL_NAMES);
  /**
   * Límite de longitud segura para procesar la cabecera Accept-Language.
   */
  private static final int MAX_ACCEPT_LANGUAGE_LENGTH = 256;
  /** Máximo de documentos seleccionados. */
  private static final int MAX_DOCUMENTS = 100;

  /**
   * Resuelve la respuesta del tutor a una interacción del alumno.
   */
  private final TutorInteractionService service;

  /**
   * Resuelve el servicio llamador y el alumno (delegado o learnerId).
   */
  private final TutorGatewayAuthorization authorization;

  /** @param serviceParam servicio de interacciones del tutor.
   * @param authorizationParam resolución de identidad del llamador. */
  public TutorInteractionController(
      TutorInteractionService serviceParam, TutorGatewayAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** Resuelve la respuesta del tutor a una interacción del alumno.
   * @param body datos de la interacción.
   * @param idempotencyKey clave de idempotencia para evitar duplicados.
   * @param acceptLanguage idioma del alumno o de la plataforma.
   * @return la respuesta del tutor; un pedido inválido responde 422 */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/interactions")
  public TutorInteractionResponse create(
      @RequestBody Request body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    var actor = authorization.requireLearner(body.learnerId());
    validate(body);
    String language = normalizeLanguage(acceptLanguage);
    var request =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                body.attemptId(),
                body.challengeId(),
                body.courseCohortId(),
                body.learnerId(),
                body.courseSectionId()),
            new TutorInteractionService.Request.Content(
                body.message(), body.conversacionId(), language),
            new TutorInteractionService.Request.Safety(body.riskLevel(), body.expectedSolution(),
                assistanceOf(body), body.hintStep()),
            body.documentIds());
    return TutorInteractionResponse.from(service.respond(request, idempotencyKey, actor));
  }

  /** @param body request being served
   * @return the assistance level, {@code null} when absent (the socratic tutor) */
  private static Assistance assistanceOf(Request body) {
    return body.assistance() == null ? null : Assistance.parse(body.assistance()).orElseThrow();
  }

  /** Normaliza el idioma preferido de la cabecera HTTP Accept-Language.
   * Descarta ponderaciones posteriores (q-values).
   * @param acceptLanguage cabecera HTTP estándar
   * @return código de idioma normalizado ("es", "en" o "pt"); los avisos fijos
   *     que todavía no tienen portugués lo tratan como español */
  public static String normalizeLanguage(String acceptLanguage) {
    if (acceptLanguage == null || acceptLanguage.isBlank()) {
      return "es";
    }
    String safeHeader =
        acceptLanguage.length() > MAX_ACCEPT_LANGUAGE_LENGTH
            ? acceptLanguage.substring(0, MAX_ACCEPT_LANGUAGE_LENGTH)
            : acceptLanguage;
    String[] parts = safeHeader.split("[,;]");
    if (parts.length == 0 || parts[0].isBlank()) {
      return "es";
    }
    String first = parts[0].trim().toLowerCase(Locale.ROOT);
    if ("en".equals(first) || first.startsWith("en-") || first.startsWith("en_")) {
      return "en";
    }
    if ("pt".equals(first) || first.startsWith("pt-") || first.startsWith("pt_")) {
      return "pt";
    }
    return "es";
  }

  /** Valida los campos obligatorios y el valor de {@code riskLevel}; si algo es
   * inválido lanza una falla codificada que responde 422.
   * @param body interacción a validar. */
  private void validate(Request body) {
    List<Map<String, Object>> missing = new ArrayList<>();
    addIfMissing(missing, body.attemptId(), "attempt_id");
    addIfMissing(missing, body.challengeId(), "challenge_id");
    addIfMissing(missing, body.courseCohortId(), "course_cohort_id");
    addIfMissing(missing, body.learnerId(), "learner_id");
    if (!missing.isEmpty()) {
      throw CatalogCodes.unprocessable(
          "attemptId, challengeId, courseCohortId y learnerId son obligatorios", missing);
    }
    if (body.documentIds() != null && (body.documentIds().isEmpty()
        || body.documentIds().size() > MAX_DOCUMENTS || body.documentIds().stream().anyMatch(Objects::isNull))) {
      throw CatalogCodes.unprocessable("document_ids debe contener entre 1 y 100 identificadores válidos",
          "document_ids", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    if (body.message() == null || body.message().isBlank()) {
      throw CatalogCodes.unprocessable("message es obligatorio", "message",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    validateAssistance(body);
    if (body.riskLevel() == null) {
      throw CatalogCodes.unprocessable("riskLevel debe ser high, medium o low", "risk_level",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (!RISK_LEVELS.contains(body.riskLevel())) {
      throw CatalogCodes.unprocessable("riskLevel debe ser high, medium o low", "risk_level",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", RISK_LEVEL_NAMES));
    }
  }

  // The tutor serves the socratic level only; the other levels belong to the assistant endpoint.
  // Unknown values fail closed.
  private static void validateAssistance(Request body) {
    if (body.assistance() != null
        && Assistance.parse(body.assistance()).filter(level -> level == Assistance.SOCRATIC_TUTOR).isEmpty()) {
      throw CatalogCodes.unprocessable("assistance debe ser SOCRATIC_TUTOR en el tutor", "assistance",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", List.of(Assistance.SOCRATIC_TUTOR.name())));
    }
    if (body.hintStep() != null && !HintStep.isValid(body.hintStep())) {
      throw CatalogCodes.unprocessable("hint_step debe estar entre 1 y 4", "hint_step",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed",
              List.of(HintStep.IDEA, HintStep.STRATEGY, HintStep.PSEUDOCODE, HintStep.SKELETON)));
    }
  }

  private static void addIfMissing(List<Map<String, Object>> missing, UUID value, String field) {
    if (value == null) {
      missing.add(CatalogCodes.fieldError(field, CatalogCodes.VALIDATION_REQUIRED, Map.of()));
    }
  }

  /** Espejo del contrato, con la solución esperada solo en memoria.
   * @param identity identificadores de la interacción
   * @param content mensaje y conversación asociada
   * @param safety nivel de riesgo y solución esperada
   * @param documentIds selección opcional de documentos */
  public record Request(
      @JsonUnwrapped Identity identity,
      @JsonUnwrapped Content content,
      @JsonUnwrapped Safety safety,
      @JsonProperty("document_ids") List<UUID> documentIds) {

    /** Constructor de compatibilidad.
     * @param identityParam identidad
     * @param contentParam contenido
     * @param safetyParam seguridad */
    public Request(Identity identityParam, Content contentParam, Safety safetyParam) {
      this(identityParam, contentParam, safetyParam, null);
    }

    /**
     * Identificadores de la interacción.
     * @param attemptId intento al que pertenece
     * @param challengeId desafío sobre el que se interactúa
     * @param courseCohortId cohorte del curso
     * @param learnerId alumno que interactúa
     * @param courseSectionId sección del curso donde está el desafío, o {@code null}
     */
    public record Identity(
        @JsonProperty("attempt_id") UUID attemptId,
        @JsonProperty("challenge_id") UUID challengeId,
        @JsonProperty("course_cohort_id") UUID courseCohortId,
        @JsonProperty("learner_id") UUID learnerId,
        @JsonProperty("course_section_id") UUID courseSectionId) {

      /** Constructor de compatibilidad sin sección.
       * @param attemptIdParam intento al que pertenece
       * @param challengeIdParam desafío sobre el que se interactúa
       * @param courseCohortIdParam cohorte del curso
       * @param learnerIdParam alumno que interactúa */
      public Identity(
          UUID attemptIdParam,
          UUID challengeIdParam,
          UUID courseCohortIdParam,
          UUID learnerIdParam) {
        this(attemptIdParam, challengeIdParam, courseCohortIdParam, learnerIdParam, null);
      }
    }

    /** Mensaje y conversación asociada.
     * @param message mensaje del alumno
     * @param conversacionId conversación asociada, o {@code null} */
    public record Content(
        String message, @JsonProperty("conversacion_id") UUID conversacionId) { }

    /** Nivel de riesgo y dato sensible de evaluación.
     * @param riskLevel nivel declarado (high/medium/low)
     * @param expectedSolution solución esperada, o {@code null}
     * @param assistance level of assistance; absent means SOCRATIC_TUTOR
     * @param hintStep hint ladder rung 1..4; absent means 1 */
    public record Safety(
        @JsonProperty("risk_level") String riskLevel,
        @JsonProperty("expected_solution") String expectedSolution,
        @JsonProperty("assistance") String assistance,
        @JsonProperty("hint_step") Integer hintStep) {
      /** Safety without the assistance fields.
       * @param riskLevelParam nivel declarado (high/medium/low)
       * @param expectedSolutionParam solución esperada, o {@code null} */
      public Safety(String riskLevelParam, String expectedSolutionParam) {
        this(riskLevelParam, expectedSolutionParam, null, null);
      }
    }

    /** @return assistance level as received, or {@code null} */
    public String assistance() {
      return safety.assistance();
    }

    /** @return hint ladder rung as received, or {@code null} */
    public Integer hintStep() {
      return safety.hintStep();
    }

    /**
     * @return identificador del intento
     */
    public UUID attemptId() {
      return identity.attemptId();
    }

    /**
     * @return identificador del desafío
     */
    public UUID challengeId() {
      return identity.challengeId();
    }

    /**
     * @return identificador de cohorte
     */
    public UUID courseCohortId() {
      return identity.courseCohortId();
    }

    /**
     * @return identificador del alumno
     */
    public UUID learnerId() {
      return identity.learnerId();
    }

    /**
     * @return identificador de sección del curso, o {@code null}
     */
    public UUID courseSectionId() {
      return identity.courseSectionId();
    }

    /**
     * @return mensaje del alumno
     */
    public String message() {
      return content.message();
    }

    /**
     * @return nivel de riesgo
     */
    public String riskLevel() {
      return safety.riskLevel();
    }

    /**
     * @return identificador de conversación
     */
    public UUID conversacionId() {
      return content.conversacionId();
    }

    /**
     * @return solución esperada, si fue provista
     */
    public String expectedSolution() {
      return safety.expectedSolution();
    }

    Request(
        UUID attemptIdParam,
        UUID challengeIdParam,
        UUID courseCohortIdParam,
        UUID learnerIdParam,
        String messageParam,
        String riskLevelParam,
        UUID conversacionIdParam) {
      this(
          new Identity(attemptIdParam, challengeIdParam, courseCohortIdParam, learnerIdParam),
          new Content(messageParam, conversacionIdParam),
          new Safety(riskLevelParam, null), null);
    }

    @Override
    public String toString() {
      return "Request[attemptId="
          + attemptId()
          + ", challengeId="
          + challengeId()
          + ", courseCohortId="
          + courseCohortId()
          + ", riskLevel="
          + riskLevel()
          + ", expectedSolution="
          + (expectedSolution() == null ? "null" : "[REDACTED]")
          + "]";
    }
  }
}
