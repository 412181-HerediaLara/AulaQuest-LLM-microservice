package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.OptimisticLockException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Traduce excepciones de dominio/infraestructura a respuestas RFC 7807. */
@RestControllerAdvice
public final class ApiExceptionHandler {
  /** Logger de infraestructura del handler. */
  private final Logger logger;
  /** Nombre de la propiedad RFC 7807 con el código corto de error. */
  private static final String PROP_ERROR = "error";

  /** Código corto de error para datos inválidos/incompletos. */
  private static final String ERROR_VALIDATION = "validation_error";
  /** Nombre de la propiedad RFC 7807 con el código detallado de calibración. */
  private static final String PROP_CODE = "code";
  /** Código corto de error para recursos inexistentes. */
  private static final String ERROR_NOT_FOUND = "not_found";
  /** Código genérico: el mensaje no corresponde a un error de calibración. */
  private static final String GENERIC_ERROR = "GENERIC_ERROR";
  /** Código estable que oculta la existencia de un recurso de calibración. */
  private static final String CALIBRATION_RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";

  /** Tipo RFC 9457 del problema de cuota diaria agotada. */
  private static final java.net.URI QUOTA_EXCEEDED_TYPE =
      java.net.URI.create("urn:tpi:llm:problem:quota-exceeded");

  /** Crea el handler con su logger de infraestructura. */
  public ApiExceptionHandler() {
    this.logger = LoggerFactory.getLogger(ApiExceptionHandler.class);
  }

  @ExceptionHandler(ConversationOwnershipException.class)
  ProblemDetail conversationOwnership(
      ConversationOwnershipException exception, HttpServletRequest request) {
    if (CALIBRATION_RESOURCE_NOT_FOUND.equals(exception.getMessage())) {
      return calibrationResourceNotFound(HttpStatus.NOT_FOUND, request);
    }
    ProblemDetail p = problem(HttpStatus.NOT_FOUND, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return p;
  }

  /** Pedido de generación inválido: 400 con todas las violaciones encontradas.
   * @param exception reglas incumplidas.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400 y la lista de violaciones. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException.class)
  ProblemDetail invalidGenerationRequest(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "El pedido de generación no es válido", request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("violations", exception.violations());
    return p;
  }

  /** Edición o regeneración que no cumple el esquema: 400 con las violaciones.
   * @param exception errores de esquema de la pregunta.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400 y las violaciones. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException.class)
  ProblemDetail invalidQuestion(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "La pregunta no cumple el esquema", request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("violations", exception.errors());
    return p;
  }

  /** Escritura sobre una versión aprobada e inmutable: 409.
   * @param exception rechazo de escritura.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409 y el código {@code draft_not_editable}. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotEditableException.class)
  ProblemDetail draftNotEditable(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotEditableException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "draft_not_editable");
    return p;
  }

  /** Tope de regeneraciones alcanzado: 409 con el límite alcanzado.
   * @param exception tope alcanzado.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409, el código y el límite. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimitReachedException.class)
  ProblemDetail regenerationLimit(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimitReachedException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "regeneration_limit_reached");
    p.setProperty("limit", exception.limit());
    return p;
  }

  /** Consulta de un borrador de un pedido que todavía no está listo: 409.
   * @param exception pedido no listo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409 y el código {@code request_not_ready}. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotReadyException.class)
  ProblemDetail draftNotReady(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotReadyException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "request_not_ready");
    return p;
  }

  /** Aprobación con preguntas pendientes: 409 con sus identificadores.
   * @param exception pendientes que bloquean la aprobación.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409 y la lista de pendientes. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.PendingQuestionsException.class)
  ProblemDetail pendingQuestions(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.PendingQuestionsException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "pending_questions");
    p.setProperty("pending_question_ids", exception.pendingQuestionIds());
    return p;
  }

  /** Aprobación con fuentes retiradas sin confirmar: 409 con las preguntas afectadas.
   * @param exception preguntas que dependen de fuentes retiradas.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409 y la lista de afectadas. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.RetiredSourcesException.class)
  ProblemDetail retiredSources(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.RetiredSourcesException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "retired_sources");
    p.setProperty("affected_question_ids", exception.affectedQuestionIds());
    return p;
  }

  /** Apertura de versión con otra ya en revisión: 409.
   * @param exception versión en revisión existente.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema 409 con el código de la versión en revisión. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftVersionInReviewException.class)
  ProblemDetail versionInReview(
      ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftVersionInReviewException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "version_in_review_exists");
    return p;
  }

  /** Material que no supera el umbral de calidad de la ingesta: 409.
   * @param exception reporte de calidad que no pasó.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409 y el reporte de calidad. */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException.class)
  ProblemDetail qualityBelowThreshold(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "quality_below_threshold");
    p.setProperty(
        "quality_report",
        ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.QualityReportResponse.from(
            exception.report()));
    return p;
  }

  /** Clave de idempotencia ya usada con otro pedido: 422.
   * @param exception error de reuso de la clave.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 422. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException.class)
  ProblemDetail idempotencyKeyReused(
      ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "idempotency_key_reused");
    return p;
  }

  /** Misma clave mientras el pedido original sigue en curso: 409.
   * @param exception pedido original todavía sin respuesta.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.RequestInProgressException.class)
  ProblemDetail requestInProgress(
      ar.edu.utn.frc.tup.piv.llm.application.exception.RequestInProgressException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "request_in_progress");
    return p;
  }

  /** Pedido de corrección de pregunta abierta inválido: 400 con cada motivo.
   * @param exception motivos del rechazo, sin el texto recibido.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400. */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException.class)
  ProblemDetail invalidCorrectionRequest(
      ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("violations", exception.violations());
    return p;
  }

  @ExceptionHandler(GoldenSetSizeException.class)
  ProblemDetail goldenSetSize(GoldenSetSizeException exception, HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, exception.getMessage(), request);
  }

  @ExceptionHandler(InvalidReferenceScoresException.class)
  ProblemDetail invalidReferenceScores(
      InvalidReferenceScoresException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("field", exception.field());
    return p;
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService
          .IncompleteGoldenSetException.class)
  ProblemDetail incompleteGoldenSet(
      ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService
              .IncompleteGoldenSetException
          exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.moderation.application.exception.AppealAlreadyExistsException
          .class)
  ProblemDetail appealAlreadyExists(
      ar.edu.utn.frc.tup.piv.llm.moderation.application.exception.AppealAlreadyExistsException
          exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, "appeal_already_exists", request);
    p.setProperty(PROP_ERROR, "appeal_already_exists");
    if (exception.getExistingAppealId() != null) {
      p.setProperty("appeal_id", exception.getExistingAppealId().toString());
    }
    return p;
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException.class)
  org.springframework.http.ResponseEntity<ProblemDetail> quotaExceeded(
      ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.TOO_MANY_REQUESTS, exception.getReason(), request);
    p.setType(QUOTA_EXCEEDED_TYPE);
    p.setTitle(
        exception.getRetryAfterSeconds() > 0
            ? "Cuota diaria agotada"
            : "Tope por desafío alcanzado");
    p.setProperty(PROP_ERROR, "quota_exceeded");
    p.setProperty("function", exception.getFunctionKey());
    var response =
        org.springframework.http.ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON);
    if (exception.getRetryAfterSeconds() > 0) {
      p.setProperty("retry_after", exception.getRetryAfterSeconds());
      response.header(
          org.springframework.http.HttpHeaders.RETRY_AFTER,
          String.valueOf(exception.getRetryAfterSeconds()));
    }
    return response.body(p);
  }

  /** "Probar conexión" demasiadas veces seguidas (HU 10087): 429 con Retry-After.
   * @param exception tope alcanzado
   * @param request petición en curso
   * @return 429 {@code rate_limited} */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ConnectionTestRateLimitedException.class)
  org.springframework.http.ResponseEntity<ProblemDetail> connectionTestRateLimited(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ConnectionTestRateLimitedException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "rate_limited");
    p.setProperty("retry_after", exception.retryAfterSeconds());
    return org.springframework.http.ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
        .header(org.springframework.http.HttpHeaders.RETRY_AFTER, String.valueOf(exception.retryAfterSeconds()))
        .body(p);
  }

  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException.class)
  ProblemDetail budgetExceeded(
      ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "budget_exceeded");
    p.setProperty("function", exception.function().name().toLowerCase(java.util.Locale.ROOT));
    return p;
  }

  /** Curso sin IA intenta usar un servicio de IA: 409 AI_DISABLED.
   * Nunca menciona si el modo fue NO_AI o UNKNOWN.
   * @param exception excepcion de la guarda con el id de la cohorte y el dominio
   * @param request peticion HTTP en curso, usada para propagar el request id
   * @return problema RFC 7807 con estado 409 y los campos del contrato */
  @ExceptionHandler(CourseAiDisabledException.class)
  ProblemDetail courseAiDisabled(
      CourseAiDisabledException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, "Este curso no usa IA.", request);
    p.setType(java.net.URI.create(CalibrationProblemDetails.TYPE_URN_PREFIX + "ai-disabled"));
    p.setTitle("AI disabled");
    p.setProperty(PROP_CODE, "AI_DISABLED");
    p.setProperty(PROP_ERROR, "ai_disabled");
    if (exception.courseCohortId() != null) {
      p.setProperty("course_cohort_id", exception.courseCohortId().toString());
    }
    return p;
  }

  /** Cursos no conoce la cohorte: 404 COURSE_COHORT_NOT_FOUND.
   * @param exception excepción con el id de la cohorte inexistente
   * @param request petición HTTP en curso, usada para propagar el request id
   * @return problema RFC 7807 con estado 404 y los campos del contrato */
  @ExceptionHandler(CourseCohortNotFoundException.class)
  ProblemDetail courseCohortNotFound(
      CourseCohortNotFoundException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.NOT_FOUND,
        "La cohorte no existe o está dada de baja.", request);
    p.setType(java.net.URI.create(
        CalibrationProblemDetails.TYPE_URN_PREFIX + "course-cohort-not-found"));
    p.setTitle("Course cohort not found");
    p.setProperty(PROP_CODE, "COURSE_COHORT_NOT_FOUND");
    p.setProperty(PROP_ERROR, "course_cohort_not_found");
    if (exception.courseCohortId() != null) {
      p.setProperty("course_cohort_id", exception.courseCohortId().toString());
    }
    return p;
  }

  /** No se pudo confirmar el permiso de calibración con Cursos: 503.
   * @param exception excepción con el id de la cohorte no verificada
   * @param request petición HTTP en curso, usada para propagar el request id
   * @return problema RFC 7807 con estado 503 y los campos del contrato */
  @ExceptionHandler(CalibrationDependencyUnavailableException.class)
  ProblemDetail calibrationDependencyUnavailable(
      CalibrationDependencyUnavailableException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE,
        "No se pudo confirmar el permiso de calibración con Cursos.", request);
    p.setType(java.net.URI.create(
        CalibrationProblemDetails.TYPE_URN_PREFIX + "calibration-dependency-unavailable"));
    p.setTitle("Calibration dependency unavailable");
    p.setProperty(PROP_CODE, "CALIBRATION_DEPENDENCY_UNAVAILABLE");
    p.setProperty(PROP_ERROR, "calibration_dependency_unavailable");
    if (exception.courseCohortId() != null) {
      p.setProperty("course_cohort_id", exception.courseCohortId().toString());
    }
    return p;
  }

  /** Nombre o URL repetidos en el mismo alcance: 409 con el campo a marcar.
   * @param exception conflicto con el campo del formulario.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException.class)
  ProblemDetail credentialConflict(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "credential_duplicated");
    p.setProperty("field", exception.field());
    return p;
  }

  /** Proveedor o modelo en uso: 409 con las funciones que lo usan.
   * @param exception uso que impide quitarlo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException.class)
  ProblemDetail credentialInUse(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "credential_in_use");
    p.setProperty("usages", exception.usages());
    return p;
  }

  /** El proveedor ya tiene sus 3 modelos: 409.
   * @param exception límite alcanzado.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 409. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException.class)
  ProblemDetail modelLimit(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "model_limit");
    return p;
  }

  /** Modelo que el proveedor no ofrece o el servidor no habilita: 400.
   * @param exception modelo rechazado.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400 y el campo a marcar. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException.class)
  ProblemDetail modelNotRegistrable(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("field", exception.field());
    return p;
  }

  /** El Vault no respondió: 503 sin detalle interno; no se guardó nada (ADR-027 §11).
   * @param exception falla del almacén de claves.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 503. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException.class)
  ProblemDetail secretStoreUnavailable(
      ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "secret_store_unavailable");
    return p;
  }

  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException.class)
  ProblemDetail providerUnavailable(
      ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "provider_unavailable");
    return p;
  }

  /** Entrada inválida del proveedor es 422 (cliente); caído/5xx es 503 — sin
   * esto salía 500 genérico, ocultando la causa.
   * @param exception excepción lanzada por el adaptador del proveedor.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 422 o 503 según el código. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException.class)
  ProblemDetail providerFailure(
      ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException exception,
      HttpServletRequest request) {
    HttpStatus status = providerStatus(exception.code());
    ProblemDetail p = problem(status, exception.getMessage(), request);
    String error = status == HttpStatus.UNPROCESSABLE_ENTITY ? ERROR_VALIDATION : "provider_unavailable";
    p.setProperty(PROP_ERROR,
        "SECRET_STORE_UNAVAILABLE".equals(exception.code()) ? "secret_store_unavailable" : error);
    p.setProperty("provider_code", exception.code());
    return p;
  }

  /** Un cambio del corpus de moderación rompe una regla de negocio: 422. El
   * mensaje es fijo y nunca incluye el texto de un mensaje.
   * @param exception regla incumplida.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 422 y el código de la regla. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation.class)
  ProblemDetail corpusRuleViolation(
      ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, exception.code());
    return p;
  }

  /** Un pedido sobre la política de moderación rompe una regla: 422, 404 o 409.
   * @param exception regla incumplida.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con el estado de su tipo y el código de la regla. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation.class)
  ProblemDetail policyRuleViolation(
      ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation exception,
      HttpServletRequest request) {
    HttpStatus status = switch (exception.kind()) {
      case INVALID -> HttpStatus.UNPROCESSABLE_ENTITY;
      case NOT_FOUND -> HttpStatus.NOT_FOUND;
      case CONFLICT -> HttpStatus.CONFLICT;
    };
    ProblemDetail p = problem(status, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, exception.code());
    exception.extras().forEach(p::setProperty);
    return p;
  }

  /** Caso del corpus de moderación inexistente: 404.
   * @param exception caso pedido.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 404. */
  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseNotFoundException.class)
  ProblemDetail corpusCaseNotFound(
      ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseNotFoundException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.NOT_FOUND, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "not_found");
    return p;
  }

  @ExceptionHandler(ResponseStatusException.class)
  ProblemDetail statusException(ResponseStatusException exception, HttpServletRequest request) {
    if (CALIBRATION_RESOURCE_NOT_FOUND.equals(exception.getReason())) {
      return calibrationResourceNotFound(
          HttpStatus.valueOf(exception.getStatusCode().value()), request);
    }
    ProblemDetail p =
        problem(
            HttpStatus.valueOf(exception.getStatusCode().value()), exception.getReason(), request);
    if (exception.getStatusCode() == HttpStatus.FORBIDDEN) {
      p.setProperty(PROP_ERROR, "forbidden");
    } else if (exception.getStatusCode() == HttpStatus.BAD_REQUEST) {
      p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    }
    return p;
  }

  @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
  ProblemDetail validationException(
      org.springframework.web.bind.MethodArgumentNotValidException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Los datos enviados no son vǭlidos o contienen campos obligatorios ausentes.",
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Cuerpo ausente o JSON mal formado: sin esto Spring respondía su JSON
   * por defecto en vez de problem+json. El detalle es fijo para no exponer
   * el mensaje interno del parser.
   * @param exception error de lectura del cuerpo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400. */
  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  ProblemDetail unreadableBody(
      org.springframework.http.converter.HttpMessageNotReadableException exception,
      HttpServletRequest request) {
    for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof RuntimeException runtimeException) {
        String calibrationCode = CalibrationProblemDetails.code(runtimeException);
        if (!GENERIC_ERROR.equals(calibrationCode)) {
          return calibrationProblem(calibrationCode, HttpStatus.BAD_REQUEST, request);
        }
      }
    }
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "El cuerpo de la petición falta o no es un JSON válido.",
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Header obligatorio ausente (p. ej. {@code Idempotency-Key}).
   * @param exception error con el nombre del header faltante.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400. */
  @ExceptionHandler(org.springframework.web.bind.MissingRequestHeaderException.class)
  ProblemDetail missingHeader(
      org.springframework.web.bind.MissingRequestHeaderException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Falta el header obligatorio " + exception.getHeaderName() + ".",
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Header, parámetro o variable de ruta con formato inválido (p. ej. un
   * {@code Idempotency-Key} que no es UUID).
   * @param exception error de conversión con el nombre del argumento.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 7807 con estado 400. */
  @ExceptionHandler(
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  ProblemDetail argumentTypeMismatch(
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "El valor de " + exception.getName() + " no tiene un formato válido.",
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException.class)
  ProblemDetail invalidDocumentSource(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "invalid_source_file");
    return p;
  }

  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException.class)
  ProblemDetail ragDocumentNotFound(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.NOT_FOUND, exception.getMessage(), request);
  }

  @ExceptionHandler(ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException.class)
  ProblemDetail ragDocumentCannotBeActivated(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "document_cannot_be_activated");
    return p;
  }

  // Transición de versión que la máquina de estados no autoriza (#3984): 409 con
  // el mismo código que el resto de los rechazos de activación.
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidMaterialVersionTransitionException.class)
  ProblemDetail invalidVersionTransition(
      ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidMaterialVersionTransitionException exception,
      HttpServletRequest request) {
    boolean activation =
        exception.to() == ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.ACTIVE;
    ProblemDetail p = problem(HttpStatus.CONFLICT, exception.getMessage(), request);
    p.setProperty(
        PROP_ERROR, activation ? "document_cannot_be_activated" : "invalid_version_transition");
    p.setProperty("from_state", stateTag(exception.from()));
    p.setProperty("to_state", stateTag(exception.to()));
    return p;
  }

  private static String stateTag(ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState state) {
    return state == null ? null : state.name().toLowerCase(java.util.Locale.ROOT);
  }

  @ExceptionHandler(EvaluatorSkillsController.UnknownSkillKeyException.class)
  ProblemDetail unknownSkillKey(
      EvaluatorSkillsController.UnknownSkillKeyException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
    p.setProperty("code", "UNKNOWN_SKILL_KEY");
    return p;
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalid(IllegalArgumentException exception, HttpServletRequest request) {
    String calibrationCode = CalibrationProblemDetails.code(exception);
    if (!GENERIC_ERROR.equals(calibrationCode)) {
      return calibrationProblem(calibrationCode, HttpStatus.UNPROCESSABLE_ENTITY, request);
    }
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
  }

  @ExceptionHandler(OptimisticLockException.class)
  ProblemDetail staleDraft(OptimisticLockException exception, HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, exception.getMessage(), request);
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException.class)
  ProblemDetail notFound(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException exception,
      HttpServletRequest request) {
    if (CALIBRATION_RESOURCE_NOT_FOUND.equals(exception.getMessage())) {
      return calibrationResourceNotFound(HttpStatus.NOT_FOUND, request);
    }
    ProblemDetail p = problem(HttpStatus.NOT_FOUND, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "not_found");
    return p;
  }

  @ExceptionHandler(IllegalStateException.class)
  ProblemDetail conflict(IllegalStateException exception, HttpServletRequest request) {
    String calibrationCode = CalibrationProblemDetails.code(exception);
    if (!GENERIC_ERROR.equals(calibrationCode)) {
      HttpStatus fallback = "CALIBRATION_DEPENDENCY_FAILURE".equals(calibrationCode)
          ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.CONFLICT;
      return calibrationProblem(calibrationCode, fallback, request);
    }
    return problem(HttpStatus.CONFLICT, exception.getMessage(), request);
  }

  /** La cohorte no tiene casos de prueba activos para el benchmark: 400.
   * @param exception ausencia de casos
   * @param request petición HTTP en curso
   * @return problema RFC 7807 con el código {@code no_benchmark_cases} */
  @ExceptionHandler(RagBenchmarkService.NoBenchmarkCasesException.class)
  ProblemDetail noBenchmarkCases(
      RagBenchmarkService.NoBenchmarkCasesException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "no_benchmark_cases");
    return p;
  }

  /** La cohorte no tiene documentos activos para el benchmark: 400.
   * @param exception ausencia de documentos
   * @param request petición HTTP en curso
   * @return problema RFC 7807 con el código {@code no_active_documents} */
  @ExceptionHandler(RagBenchmarkService.NoActiveDocumentsException.class)
  ProblemDetail noActiveDocuments(
      RagBenchmarkService.NoActiveDocumentsException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "no_active_documents");
    return p;
  }

  /** La vectorización del benchmark falló: 503, la corrida no se falsea.
   * @param exception falla de embeddings
   * @param request petición HTTP en curso
   * @return problema RFC 7807 con el código {@code embedding_unavailable} */
  @ExceptionHandler(RagBenchmarkService.BenchmarkEmbeddingException.class)
  ProblemDetail benchmarkEmbedding(
      RagBenchmarkService.BenchmarkEmbeddingException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "embedding_unavailable");
    return p;
  }

  /** Falla de almacenamiento limitada a model assignments: 503 sin causa JDBC.
   * @param exception falla de persistencia administrativa.
   * @param request petición HTTP en curso.
   * @return problema RFC 7807 seguro. */
  @ExceptionHandler(ModelAssignmentPersistenceException.class)
  ProblemDetail modelAssignmentPersistence(
      ModelAssignmentPersistenceException exception, HttpServletRequest request) {
    ProblemDetail p = problem(
        HttpStatus.SERVICE_UNAVAILABLE, "No se pudo administrar la configuración de modelos", request);
    p.setProperty(PROP_ERROR, "model_assignment_unavailable");
    return p;
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail invalidData(DataIntegrityViolationException exception, HttpServletRequest request) {
    String cause = exception.getMostSpecificCause().getMessage();
    logger.warn("Data integrity error while handling {}: {}", request.getRequestURI(), cause);
    String detail =
        cause != null && cause.contains("golden_set_cases_reference_scores_check")
            ? "No se pudo copiar la versión porque uno de sus casos tiene puntajes de referencia"
                + " incompatibles. Editá o recreá el caso y volvé a publicar."
            : cause != null && cause.contains("idx_rag_bm_cases_cohort_query")
                ? "Ya existe un caso de benchmark con esa consulta para la cohorte."
                : cause != null
                        && cause.contains("model_deployments_adapter_id_model_id_model_version_key")
                    ? "Ese modelo ya existe. Se reutilizará al asignarlo a una tarjeta; volvé a"
                        + " intentar."
                    : "Los datos no cumplen el formato requerido; revisá los puntajes y campos"
                        + " obligatorios.";
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, detail, request);
  }

  private HttpStatus providerStatus(String code) {
    if (code == null) {
      return HttpStatus.SERVICE_UNAVAILABLE;
    }
    return switch (code) {
      case "INVALID_PROVIDER",
              "PROVIDER_NOT_INSTALLED",
              "INVALID_CONFIGURATION",
              "INVALID_CREDENTIAL",
              "PROVIDER_AUTHENTICATION_FAILED",
              "PROVIDER_INVALID_REQUEST",
              "PROVIDER_MODEL_NOT_FOUND" ->
          HttpStatus.UNPROCESSABLE_ENTITY;
      default ->
          code.startsWith("PROVIDER_HTTP_4")
              ? HttpStatus.UNPROCESSABLE_ENTITY
              : HttpStatus.SERVICE_UNAVAILABLE;
    };
  }

  private ProblemDetail problem(HttpStatus status, String detail, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    String requestId = request.getHeader("X-Request-Id");
    if (requestId == null) {
      Object attr = request.getAttribute("X-Request-Id");
      if (attr != null) {
        requestId = attr.toString();
      }
    }
    problem.setProperty("request_id", requestId);
    String traceparent = request.getHeader("traceparent");
    if (traceparent != null) {
      problem.setProperty("traceparent", traceparent);
    }
    return problem;
  }

  private ProblemDetail calibrationResourceNotFound(HttpStatus status, HttpServletRequest request) {
    ProblemDetail p = problem(status, "El recurso solicitado no está disponible", request);
    p.setTitle("Recurso no disponible");
    p.setProperty(PROP_CODE, CALIBRATION_RESOURCE_NOT_FOUND);
    p.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return p;
  }

  private ProblemDetail calibrationProblem(
      String code, HttpStatus fallback, HttpServletRequest request) {
    ProblemDetail result =
        problem(
            CalibrationProblemDetails.status(code, fallback),
            CalibrationProblemDetails.problemDetail(code),
            request);
    result.setType(CalibrationProblemDetails.type(code));
    result.setProperty(PROP_CODE, code);
    return result;
  }

  @ExceptionHandler(
      CalibrationManualVerificationController.CalibrationVerificationNotFoundException.class)
  ProblemDetail calibrationVerificationNotFound(
      CalibrationManualVerificationController.CalibrationVerificationNotFoundException exception,
      HttpServletRequest request) {
    return calibrationResourceNotFound(HttpStatus.NOT_FOUND, request);
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.SnapshotSizeException
          .class)
  org.springframework.http.ResponseEntity<ProblemDetail> presetSnapshotTooLarge(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.SnapshotSizeException
          exception,
      HttpServletRequest request) {
    return org.springframework.http.ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
        .body(problem(HttpStatus.PAYLOAD_TOO_LARGE, exception.getMessage(), request));
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService
          .InvalidPresetVisibilityException.class)
  ProblemDetail invalidPresetVisibility(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService
              .InvalidPresetVisibilityException
          exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService
          .CourseVisibilityException.class)
  ProblemDetail presetCourseForbidden(
      ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService
              .CourseVisibilityException
          exception,
      HttpServletRequest request) {
    return problem(HttpStatus.FORBIDDEN, exception.getMessage(), request);
  }

  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService
          .CalibrationOperationNotAllowedException.class)
  ProblemDetail calibrationOperationNotAllowed(
      ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService
              .CalibrationOperationNotAllowedException
          exception,
      HttpServletRequest request) {
    ProblemDetail detail = problem(HttpStatus.FORBIDDEN, exception.getMessage(), request);
    detail.setProperty(PROP_ERROR, "CALIBRATION_OPERATION_NOT_ALLOWED");
    return detail;
  }

  /** Mapea un golden set derivado incompleto sin exponer los casos.
   * @param exception derivación incompleta.
   * @param request petición HTTP en curso.
   * @return problema RFC 7807 seguro. */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetIncompleteException.class)
  ProblemDetail incompleteDerivedGoldenSet(
      ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetIncompleteException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(HttpStatus.BAD_REQUEST, "CALIBRATION_GOLDEN_SET_INCOMPLETE", request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_CODE, "CALIBRATION_GOLDEN_SET_INCOMPLETE");
    p.setProperty("missing_references", exception.missingCount());
    return p;
  }

  /** Mapea los errores de cuota y de cancelación de calibración a problemas estables.
   * @param exception falla de la aplicación.
   * @param request petición HTTP en curso.
   * @return problema RFC 7807. */
  @ExceptionHandler({
    ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationCancellationUnsupportedException
        .class,
    ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationBudgetExceededException.class
  })
  ProblemDetail calibrationOperationFailure(RuntimeException exception, HttpServletRequest request) {
    String code = exception.getMessage();
    HttpStatus status =
        "CALIBRATION_CANCELLATION_UNSUPPORTED".equals(code)
            ? HttpStatus.CONFLICT
            : HttpStatus.PAYLOAD_TOO_LARGE;
    ProblemDetail result =
        problem(status, "La operación de calibración no pudo completarse.", request);
    result.setProperty(PROP_CODE, code);
    result.setType(CalibrationProblemDetails.type(code));
    return result;
  }

  /** Conflicto de calibración con código estable: 409 con {@code code}
   * y el detalle en castellano, para que la UI no lea el texto.
   * @param exception conflicto con su código
   * @param request petición HTTP en curso
   * @return problema RFC 7807 con {@code code} */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException.class)
  ProblemDetail calibrationConflict(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException exception,
      HttpServletRequest request) {
    return codedCalibrationProblem(
        HttpStatus.CONFLICT, exception.code(), exception.getMessage(), request);
  }

  /** Pedido de calibración inválido con código: 422 con {@code code}.
   * @param exception rechazo con su código
   * @param request petición HTTP en curso
   * @return problema RFC 7807 con {@code code} */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationRejectedException.class)
  ProblemDetail calibrationRejected(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationRejectedException exception,
      HttpServletRequest request) {
    return codedCalibrationProblem(
        HttpStatus.UNPROCESSABLE_ENTITY, exception.code(), exception.getMessage(), request);
  }

  private ProblemDetail codedCalibrationProblem(
      HttpStatus status, String code, String detail, HttpServletRequest request) {
    ProblemDetail result = problem(status, detail, request);
    result.setType(CalibrationProblemDetails.type(code));
    result.setProperty(PROP_CODE, code);
    return result;
  }

  /** Expone como 409 al perdedor de una activación concurrente.
   * @param request petición HTTP en curso.
   * @return problema RFC 7807 con el código estable de conflicto. */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationActivationConflictException
          .class)
  ProblemDetail calibrationActivationConflict(HttpServletRequest request) {
    ProblemDetail result = problem(HttpStatus.CONFLICT, "La calibración ya fue activada", request);
    result.setProperty(PROP_CODE, "CALIBRATION_ACTIVATION_CONFLICT");
    return result;
  }

  /** Expone una política no configurada como conflicto de dominio.
   * @param request petición HTTP en curso
   * @return problema RFC 7807 del conflicto */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationPolicyNotConfiguredException.class)
  ProblemDetail calibrationPolicyNotConfigured(HttpServletRequest request) {
    ProblemDetail result = problem(HttpStatus.CONFLICT, "Política de calibración no configurada", request);
    result.setProperty(PROP_CODE, "CALIBRATION_POLICY_NOT_CONFIGURED");
    return result;
  }

  /** Expone como 409 el conflicto de revisión de un borrador.
   * @param request petición HTTP en curso
   * @return problema RFC 7807 del borrador */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException.class)
  ProblemDetail calibrationDraftRevisionConflict(HttpServletRequest request) {
    ProblemDetail result = problem(HttpStatus.CONFLICT, "La revisión del borrador cambió", request);
    result.setProperty(PROP_CODE, "CALIBRATION_DRAFT_REVISION_CONFLICT");
    return result;
  }
}
