package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.TutorInteractionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.Locale;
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
@RestController
@RequestMapping("${app.api.private-path}/tutor")
public class TutorInteractionController {
  /** Valores válidos de {@code riskLevel} en la petición. */
  private static final Set<String> RISK_LEVELS = Set.of("high", "medium", "low");
  /** Límite de longitud segura para procesar la cabecera Accept-Language. */
  private static final int MAX_ACCEPT_LANGUAGE_LENGTH = 256;

  /** Resuelve la respuesta del tutor a una interacción del alumno. */
  private final TutorInteractionService service;

  /** Resuelve el servicio llamador y el alumno (delegado o learnerId). */
  private final TutorGatewayAuthorization authorization;

  /** @param serviceParam servicio de interacciones del tutor.
   * @param authorizationParam resolución de identidad del llamador. */
  public TutorInteractionController(
      TutorInteractionService serviceParam, TutorGatewayAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** @param body datos de la interacción.
   * @param idempotencyKey clave de idempotencia para evitar duplicados.
   * @param acceptLanguage cabecera HTTP estándar de idioma del alumno/plataforma.
   * @return la respuesta del tutor.
   * @throws IllegalArgumentException si faltan campos o {@code riskLevel}
   *     es inválido */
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
            new TutorInteractionService.Request.Safety(body.riskLevel(), body.expectedSolution()));
    return TutorInteractionResponse.from(service.respond(request, idempotencyKey, actor));
  }

  /** Normaliza el idioma preferido de la cabecera HTTP Accept-Language.
   * Descarta ponderaciones posteriores (q-values).
   * @param acceptLanguage cabecera HTTP estándar
   * @return código de idioma normalizado ("es" o "en") */
  static String normalizeLanguage(String acceptLanguage) {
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
    return "es";
  }

  /** Valida los campos obligatorios y el valor de {@code riskLevel}.
   * @param body interacción a validar.
   * @throws IllegalArgumentException si faltan campos o {@code riskLevel}
   *     es inválido */
  private void validate(Request body) {
    if (body.attemptId() == null
        || body.challengeId() == null
        || body.courseCohortId() == null
        || body.learnerId() == null) {
      throw new IllegalArgumentException(
          "attemptId, challengeId, courseCohortId y learnerId son obligatorios");
    }
    if (body.message() == null || body.message().isBlank()) {
      throw new IllegalArgumentException("message es obligatorio");
    }
    if (body.riskLevel() == null || !RISK_LEVELS.contains(body.riskLevel())) {
      throw new IllegalArgumentException("riskLevel debe ser high, medium o low");
    }
  }

  /** Espejo del contrato, con la solución esperada solo en memoria.
   * @param identity identificadores de la interacción
   * @param content mensaje y conversación asociada
   * @param safety nivel de riesgo y solución esperada */
  public record Request(
      @JsonUnwrapped Identity identity,
      @JsonUnwrapped Content content,
      @JsonUnwrapped Safety safety) {

    /** Identificadores de la interacción.
     * @param attemptId intento al que pertenece
     * @param challengeId desafío sobre el que se interactúa
     * @param courseCohortId cohorte del curso
     * @param learnerId alumno que interactúa
     * @param courseSectionId sección del curso donde está el desafío, o {@code null} */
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
     * @param expectedSolution solución esperada, o {@code null} */
    public record Safety(
        @JsonProperty("risk_level") String riskLevel,
        @JsonProperty("expected_solution") String expectedSolution) { }

    /** @return identificador del intento */
    public UUID attemptId() {
      return identity.attemptId();
    }

    /** @return identificador del desafío */
    public UUID challengeId() {
      return identity.challengeId();
    }

    /** @return identificador de cohorte */
    public UUID courseCohortId() {
      return identity.courseCohortId();
    }

    /** @return identificador del alumno */
    public UUID learnerId() {
      return identity.learnerId();
    }

    /** @return identificador de sección del curso, o {@code null} */
    public UUID courseSectionId() {
      return identity.courseSectionId();
    }

    /** @return mensaje del alumno */
    public String message() {
      return content.message();
    }

    /** @return nivel de riesgo */
    public String riskLevel() {
      return safety.riskLevel();
    }

    /** @return identificador de conversación */
    public UUID conversacionId() {
      return content.conversacionId();
    }

    /** @return solución esperada, si fue provista */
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
          new Safety(riskLevelParam, null));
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
