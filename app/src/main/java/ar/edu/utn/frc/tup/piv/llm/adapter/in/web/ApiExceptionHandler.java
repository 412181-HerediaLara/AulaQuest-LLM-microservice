package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.QualityReportResponse;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringFailedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationActivationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationBudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationCancellationUnsupportedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationPolicyNotConfiguredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetIncompleteException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.OptimisticLockException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.InteractionLimitReachedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyRateLimitException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotEditableException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftVersionInReviewException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PendingQuestionsException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimitReachedException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetiredSourcesException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidMaterialVersionTransitionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSessionNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImageNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.exception.AppealAlreadyExistsException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Traduce excepciones de dominio/infraestructura a respuestas RFC 9457. */
@RestControllerAdvice
public final class ApiExceptionHandler {
  /** Logger de infraestructura del handler. */
  private final Logger logger;
  /** Tokens de calibración que conservan el type URN que emitía el handler de ISE. */
  private static final Set<String> CALIBRATION_TOKEN_CODES = Set.of(
      "CALIBRATION_OVERLAY_REVISION_CONFLICT",
      "CALIBRATION_BASELINE_NOT_FOUND",
      "CALIBRATION_CALLER_NOT_FOUND",
      "CALIBRATION_RESOURCE_NOT_ELIGIBLE",
      "MANUAL_VERIFICATION_REASON_REQUIRED",
      "VERIFICATION_NOT_FOUND",
      "VERIFICATION_ALREADY_OPEN",
      "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE",
      "CALIBRATED_PROVIDER_UNAVAILABLE",
      "REACTIVATION_PRECONDITION_FAILED",
      "CALIBRATION_ACTIVATION_CONFLICT",
      "CALIBRATION_ACTIVATION_NOT_ACTIVE",
      "CALIBRATION_RUN_NOT_FOUND",
      "CALIBRATION_RUN_TARGETS_MISSING",
      "CALIBRATION_CHALLENGE_NOT_ELIGIBLE",
      "CALIBRATION_REBASE_CONFLICT",
      "CALIBRATION_PRECONDITION_REQUIRED",
      "CALIBRATION_OVERLAY_INVALID",
      "CALIBRATION_OVERLAY_WEIGHT_INVALID",
      "CALIBRATION_OVERLAY_SKILL_INVALID",
      "CALIBRATION_DRAFT_EXPIRED",
      "CALIBRATION_GOLDEN_SET_NOT_AVAILABLE");

  /** Nombre de la propiedad RFC 9457 con el código corto histórico. */
  private static final String PROP_ERROR = "error";
  /** Espera por defecto del 503 de la key del docente (propuesto). */
  private static final long TEACHER_KEY_RETRY_AFTER_SECONDS = 60L;
  /** Nombre de la propiedad RFC 7807 con la lista de violaciones. */
  private static final String PROP_VIOLATIONS = "violations";

  /** Código corto de error para datos inválidos/incompletos. */
  private static final String ERROR_VALIDATION = "validation_error";
  /** Nombre de la propiedad RFC 9457 con el código detallado de calibración. */
  private static final String PROP_CODE = "code";
  /** Código corto de error para recursos inexistentes. */
  private static final String ERROR_NOT_FOUND = "not_found";
  /** Valor de la extensión {@code error} cuando la función no tiene modelo asignado. */
  private static final String ERROR_MODEL_NOT_ASSIGNED = "model_not_assigned";
  /** Código genérico: el mensaje no corresponde a un error de calibración. */
  private static final String GENERIC_ERROR = "GENERIC_ERROR";
  /** Código estable que oculta la existencia de un recurso de calibración. */
  private static final String CALIBRATION_RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";
  /** Nombre de cable del campo de formulario marcado. */
  private static final String PROP_FIELD = "field";
  /** Nombre de cable de la función destinataria del consumo. */
  private static final String PROP_FUNCTION = "function";
  /** Nombre del parámetro con la dependencia caída. */
  private static final String PARAM_DEPENDENCY = "dependency";
  /** Dependencia que atiende las llamadas a modelos y embeddings. */
  private static final String DEPENDENCY_LLM_PROVIDER = "llm-provider";
  /** Código público de indisponibilidad del almacén de claves. */
  private static final String SECRET_STORE_UNAVAILABLE = "SECRET_STORE_UNAVAILABLE";

  /** Tipo RFC 9457 del problema de cuota diaria agotada. */
  private static final URI QUOTA_EXCEEDED_TYPE =
      URI.create("urn:tpi:llm:problem:quota-exceeded");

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
    ProblemDetail p =
        problem(HttpStatus.NOT_FOUND, exception.getMessage(), LlmErrorCode.LLM_CONVERSATION_NOT_FOUND, request);
    p.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return p;
  }

  /**
   * Manual, sesión o guía de ayuda inexistente, ajena o de otra organización.
   *
   * @param exception excepción capturada
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 404
   */
  @ExceptionHandler({
      HelpManualNotFoundException.class,
      HelpStepImageNotFoundException.class,
      HelpChatSessionNotFoundException.class,
      HelpFeatureNotFoundException.class
  })
  ProblemDetail helpResourceNotFound(RuntimeException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.NOT_FOUND, exception.getMessage(), LlmErrorCode.NOT_FOUND, request);
    p.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return p;
  }

  /**
   * Ruta de pantalla inválida o guías inexistentes en el lote: 422.
   *
   * @param exception ruta o lote inválido
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 422
   */
  @ExceptionHandler(HelpInvalidRouteException.class)
  ProblemDetail helpInvalidRoute(HelpInvalidRouteException exception, HttpServletRequest request) {
    ProblemDetail p = problem(
        HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), LlmErrorCode.LLM_HELP_ROUTE_INVALID, request);
    p.setProperty(PROP_ERROR, "invalid_route");
    return p;
  }

  /**
   * PDF demasiado grande: 413 Payload Too Large.
   *
   * @param exception fallo de tamaño
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 413
   */
  @ExceptionHandler(HelpPdfTooLargeException.class)
  ProblemDetail helpPdfTooLarge(HelpPdfTooLargeException exception, HttpServletRequest request) {
    return problem(HttpStatus.PAYLOAD_TOO_LARGE, exception.getMessage(), LlmErrorCode.PAYLOAD_TOO_LARGE, request);
  }

  /**
   * Carga concurrente del mismo rol: 409 Conflict.
   *
   * @param exception conflicto de carga
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 409
   */
  @ExceptionHandler(HelpManualConflictException.class)
  ProblemDetail helpManualConflict(HelpManualConflictException exception, HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, exception.getMessage(), LlmErrorCode.CONFLICT, request);
  }

  /**
   * Parámetro de consulta de ayuda no reconocido: 400 Bad Request.
   *
   * @param exception parámetro inválido
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 400
   */
  @ExceptionHandler(HelpInvalidParameterException.class)
  ProblemDetail helpInvalidParameter(HelpInvalidParameterException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), LlmErrorCode.VALIDATION_ERROR, request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /**
   * Validación de formato de PDF de manual de ayuda: 400 Bad Request.
   *
   * @param exception fallo de validación
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 400
   */
  @ExceptionHandler(HelpPdfValidationException.class)
  ProblemDetail helpPdfValidation(HelpPdfValidationException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(), LlmErrorCode.VALIDATION_ERROR, request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /**
   * Documento PDF sin texto digital extraíble: 422 Unprocessable Entity.
   *
   * @param exception fallo de extracción
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 422
   */
  @ExceptionHandler(HelpPdfExtractionException.class)
  ProblemDetail helpPdfExtraction(HelpPdfExtractionException exception, HttpServletRequest request) {
    ProblemDetail p = problem(
        HttpStatus.UNPROCESSABLE_ENTITY,
        exception.getMessage(),
        LlmErrorCode.LLM_RAG_INVALID_SOURCE_FILE,
        request);
    p.setProperty(PROP_ERROR, "unprocessable_file");
    return p;
  }

  /**
   * Usuario sin permisos para la ayuda: 403 Forbidden.
   *
   * @param exception fallo de autorización de audiencia
   * @param request petición HTTP
   * @return problema RFC 7807 con estado 403
   */
  @ExceptionHandler(HelpAudienceForbiddenException.class)
  ProblemDetail helpAudienceForbidden(HelpAudienceForbiddenException exception, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.FORBIDDEN, exception.getMessage(), LlmErrorCode.FORBIDDEN, request);
    p.setProperty(PROP_ERROR, "forbidden");
    return p;
  }

  /** Pedido de generación inválido: 400 con todas las violaciones encontradas.
   * @param exception reglas incumplidas.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 400 y la lista de violaciones. */
  @ExceptionHandler(InvalidGenerationRequestException.class)
  ProblemDetail invalidGenerationRequest(
      InvalidGenerationRequestException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "El pedido de generación no es válido",
            LlmErrorCode.VALIDATION_ERROR,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty("violations", exception.violations());
    p.setProperty(ProblemDetailsFactory.ERRORS, generationErrors(exception.details()));
    return p;
  }

  /** Edición o regeneración que no cumple el esquema: 400 con las violaciones.
   * @param exception errores de esquema de la pregunta.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 400 y las violaciones. */
  @ExceptionHandler(InvalidQuestionException.class)
  ProblemDetail invalidQuestion(
      InvalidQuestionException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "La pregunta no cumple el esquema",
            LlmErrorCode.VALIDATION_ERROR,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_VIOLATIONS, exception.errors());
    return p;
  }

  /** Escritura sobre una versión aprobada e inmutable: 409.
   * @param exception rechazo de escritura.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409 y el código {@code draft_not_editable}. */
  @ExceptionHandler(DraftNotEditableException.class)
  ProblemDetail draftNotEditable(
      DraftNotEditableException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_DRAFT_NOT_EDITABLE,
            request);
    p.setProperty(PROP_ERROR, "draft_not_editable");
    return p;
  }

  /** Tope de regeneraciones alcanzado: 409 con el límite alcanzado.
   * @param exception tope alcanzado.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409, el código y el límite. */
  @ExceptionHandler(RegenerationLimitReachedException.class)
  ProblemDetail regenerationLimit(
      RegenerationLimitReachedException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_REGENERATION_LIMIT_REACHED,
            Map.of("limit", exception.limit()),
            request);
    p.setProperty(PROP_ERROR, "regeneration_limit_reached");
    p.setProperty("limit", exception.limit());
    return p;
  }

  /** Consulta de un borrador de un pedido que todavía no está listo: 409.
   * @param exception pedido no listo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409 y el código {@code request_not_ready}. */
  @ExceptionHandler(DraftNotReadyException.class)
  ProblemDetail draftNotReady(
      DraftNotReadyException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_GENERATION_REQUEST_NOT_READY,
            request);
    p.setProperty(PROP_ERROR, "request_not_ready");
    return p;
  }

  /** Aprobación con preguntas pendientes: 409 con sus identificadores.
   * @param exception pendientes que bloquean la aprobación.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409 y la lista de pendientes. */
  @ExceptionHandler(PendingQuestionsException.class)
  ProblemDetail pendingQuestions(
      PendingQuestionsException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_DRAFT_PENDING_QUESTIONS,
            Map.of("pendingQuestionIds", exception.pendingQuestionIds()),
            request);
    p.setProperty(PROP_ERROR, "pending_questions");
    p.setProperty("pending_question_ids", exception.pendingQuestionIds());
    return p;
  }

  /** Aprobación con fuentes retiradas sin confirmar: 409 con las preguntas afectadas.
   * @param exception preguntas que dependen de fuentes retiradas.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409 y la lista de afectadas. */
  @ExceptionHandler(RetiredSourcesException.class)
  ProblemDetail retiredSources(
      RetiredSourcesException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_DRAFT_RETIRED_SOURCES,
            Map.of("affectedQuestionIds", exception.affectedQuestionIds()),
            request);
    p.setProperty(PROP_ERROR, "retired_sources");
    p.setProperty("affected_question_ids", exception.affectedQuestionIds());
    return p;
  }

  /** Apertura de versión con otra ya en revisión: 409.
   * @param exception versión en revisión existente.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema 409 con el código de la versión en revisión. */
  @ExceptionHandler(DraftVersionInReviewException.class)
  ProblemDetail versionInReview(
      DraftVersionInReviewException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_DRAFT_VERSION_IN_REVIEW,
            request);
    p.setProperty(PROP_ERROR, "version_in_review_exists");
    return p;
  }

  /** Material que no supera el umbral de calidad de la ingesta: 409.
   * @param exception reporte de calidad que no pasó.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409 y el reporte de calidad. */
  @ExceptionHandler(
      IngestionQualityBelowThresholdException.class)
  ProblemDetail qualityBelowThreshold(
      IngestionQualityBelowThresholdException exception,
      HttpServletRequest request) {
    var report =
        QualityReportResponse.from(
            exception.report());
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_RAG_QUALITY_BELOW_THRESHOLD,
            Map.of("qualityReport", report),
            request);
    p.setProperty(PROP_ERROR, "quality_below_threshold");
    p.setProperty("quality_report", report);
    return p;
  }

  /** Clave de idempotencia ya usada con otro pedido: 422.
   * @param exception error de reuso de la clave.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 422. */
  @ExceptionHandler(IdempotencyKeyReusedException.class)
  ProblemDetail idempotencyKeyReused(
      IdempotencyKeyReusedException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getMessage(),
            LlmErrorCode.LLM_IDEMPOTENCY_KEY_REUSED,
            request);
    p.setProperty(PROP_ERROR, "idempotency_key_reused");
    return p;
  }

  /** Invalid ChangeSet request: 400 with every violation.
   * @param exception rejection reasons.
   * @param request current HTTP request.
   * @return RFC 7807 problem with status 400. */
  @ExceptionHandler(
      InvalidAuthoringRequestException.class)
  ProblemDetail invalidAuthoringRequest(
      InvalidAuthoringRequestException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "The ChangeSet request is invalid",
            LlmErrorCode.VALIDATION_ERROR,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_VIOLATIONS, exception.violations());
    return p;
  }

  /** The ChangeSet is still being generated: 409.
   * @param exception request not ready.
   * @param request current HTTP request.
   * @return RFC 7807 problem with status 409. */
  @ExceptionHandler(
      AuthoringNotReadyException.class)
  ProblemDetail authoringNotReady(
      AuthoringNotReadyException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_AUTHORING_NOT_READY,
            request);
    p.setProperty(PROP_ERROR, "authoring_not_ready");
    return p;
  }

  /** The request expired: 410.
   * @param exception expired request.
   * @param request current HTTP request.
   * @return RFC 7807 problem with status 410. */
  @ExceptionHandler(
      AuthoringExpiredException.class)
  ProblemDetail authoringExpired(
      AuthoringExpiredException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.GONE,
            exception.getMessage(),
            LlmErrorCode.LLM_AUTHORING_EXPIRED,
            request);
    p.setProperty(PROP_ERROR, "authoring_expired");
    return p;
  }

  /** The request failed: 409 with the safe code.
   * @param exception request failure.
   * @param request current HTTP request.
   * @return RFC 7807 problem with status 409. */
  @ExceptionHandler(
      AuthoringFailedException.class)
  ProblemDetail authoringFailed(
      AuthoringFailedException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_AUTHORING_FAILED,
            request);
    p.setProperty(PROP_ERROR, "authoring_failed");
    p.setProperty("failure_code", exception.code());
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
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_REQUEST_IN_PROGRESS,
            request);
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
    ProblemDetail p =
        problem(HttpStatus.BAD_REQUEST, exception.getMessage(), LlmErrorCode.VALIDATION_ERROR, request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_VIOLATIONS, exception.violations());
    return p;
  }

  @ExceptionHandler(GoldenSetSizeException.class)
  ProblemDetail goldenSetSize(GoldenSetSizeException exception, HttpServletRequest request) {
    return problem(
        HttpStatus.CONFLICT,
        exception.getMessage(),
        LlmErrorCode.LLM_GOLDEN_SET_SIZE_INVALID,
        request);
  }

  @ExceptionHandler(InvalidReferenceScoresException.class)
  ProblemDetail invalidReferenceScores(
      InvalidReferenceScoresException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            exception.getMessage(),
            LlmErrorCode.LLM_GOLDEN_SET_REFERENCE_SCORES_INVALID,
            Map.of(PROP_FIELD, exception.field()),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_FIELD, exception.field());
    return p;
  }

  @ExceptionHandler(
      CalibrationRunService
          .IncompleteGoldenSetException.class)
  ProblemDetail incompleteGoldenSet(
      CalibrationRunService
              .IncompleteGoldenSetException
          exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            exception.getMessage(),
            LlmErrorCode.LLM_GOLDEN_SET_INCOMPLETE,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  @ExceptionHandler(
      AppealAlreadyExistsException
          .class)
  ProblemDetail appealAlreadyExists(
      AppealAlreadyExistsException
          exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            "appeal_already_exists",
            LlmErrorCode.LLM_APPEAL_ALREADY_EXISTS,
            exception.params(),
            request);
    p.setProperty(PROP_ERROR, "appeal_already_exists");
    if (exception.getExistingAppealId() != null) {
      p.setProperty("appeal_id", exception.getExistingAppealId().toString());
    }
    return p;
  }

  @ExceptionHandler(
      QuotaExceededException.class)
  ResponseEntity<ProblemDetail> quotaExceeded(
      QuotaExceededException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.TOO_MANY_REQUESTS,
            exception.getMessage(),
            LlmErrorCode.LLM_QUOTA_EXCEEDED,
            Map.of(PROP_FUNCTION, exception.getFunctionKey()),
            request);
    p.setType(QUOTA_EXCEEDED_TYPE);
    p.setTitle(
        exception.getRetryAfterSeconds() > 0
            ? "Cuota diaria agotada"
            : "Tope por desafío alcanzado");
    p.setProperty(PROP_ERROR, "quota_exceeded");
    p.setProperty(PROP_FUNCTION, exception.getFunctionKey());
    var response =
        ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON);
    if (exception.getRetryAfterSeconds() > 0) {
      p.setProperty("retry_after", exception.getRetryAfterSeconds());
      p.setProperty(
          ProblemDetailsFactory.PARAMS,
          Map.of(
              PROP_FUNCTION, exception.getFunctionKey(),
              "retryAfterSeconds", exception.getRetryAfterSeconds()));
      response.header(
          HttpHeaders.RETRY_AFTER,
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
  ResponseEntity<ProblemDetail> connectionTestRateLimited(
      ar.edu.utn.frc.tup.piv.llm.application.exception.ConnectionTestRateLimitedException exception,
      HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage(), request);
    p.setProperty(PROP_ERROR, "rate_limited");
    p.setProperty("retry_after", exception.retryAfterSeconds());
    ProblemDetailsFactory.decorate(p, LlmErrorCode.RATE_LIMITED.code(),
        Map.of("retryAfterSeconds", exception.retryAfterSeconds()));
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(exception.retryAfterSeconds()))
        .body(p);
  }

  @ExceptionHandler(BudgetExceededException.class)
  ProblemDetail budgetExceeded(
      BudgetExceededException exception,
      HttpServletRequest request) {
    String function = exception.function().name().toLowerCase(Locale.ROOT);
    ProblemDetail p =
        problem(
            HttpStatus.TOO_MANY_REQUESTS,
            exception.getMessage(),
            LlmErrorCode.LLM_AI_BUDGET_EXHAUSTED,
            Map.of(PROP_FUNCTION, function),
            request);
    p.setProperty(PROP_ERROR, "budget_exceeded");
    p.setProperty(PROP_FUNCTION, function);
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
    ProblemDetail p = aiDisabled("Este curso no usa IA.", request);
    Map<String, Object> params = new LinkedHashMap<>();
    if (exception.courseCohortId() != null) {
      p.setProperty("course_cohort_id", exception.courseCohortId().toString());
      params.put("courseCohortId", exception.courseCohortId().toString());
    }
    return ProblemDetailsFactory.decorate(p, LlmErrorCode.AI_DISABLED.code(), params);
  }

  /** El asistente de rúbricas con el camino con IA apagado: el mismo 409
   * {@code ai_disabled}, pero sin culpar al curso ni nombrarlo.
   * @param exception falla del asistente, sin datos del curso
   * @param request petición HTTP en curso, usada para propagar el request id
   * @return problema RFC 7807 con estado 409 y un detalle neutro */
  @ExceptionHandler(
      ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricAssistantDisabledException.class)
  ProblemDetail rubricAssistantDisabled(
      ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricAssistantDisabledException exception,
      HttpServletRequest request) {
    ProblemDetail p = aiDisabled(
        "El asistente de rúbricas no está disponible. Escribí la rúbrica o elegí una predefinida.",
        request);
    return ProblemDetailsFactory.decorate(p, LlmErrorCode.AI_DISABLED.code(), Map.of());
  }

  private ProblemDetail aiDisabled(String detail, HttpServletRequest request) {
    ProblemDetail p = problem(HttpStatus.CONFLICT, detail, request);
    p.setType(URI.create(CalibrationProblemDetails.TYPE_URN_PREFIX + "ai-disabled"));
    p.setTitle("AI disabled");
    p.setProperty(PROP_ERROR, "ai_disabled");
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
    p.setType(URI.create(
        CalibrationProblemDetails.TYPE_URN_PREFIX + "course-cohort-not-found"));
    p.setTitle("Course cohort not found");
    p.setProperty(PROP_ERROR, "course_cohort_not_found");
    return ProblemDetailsFactory.decorate(
        p, LlmErrorCode.LLM_COURSE_COHORT_NOT_FOUND.code(), cohortParams(p, exception.courseCohortId(), null));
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
    p.setType(URI.create(
        CalibrationProblemDetails.TYPE_URN_PREFIX + "calibration-dependency-unavailable"));
    p.setTitle("Calibration dependency unavailable");
    p.setProperty(PROP_ERROR, "calibration_dependency_unavailable");
    return ProblemDetailsFactory.decorate(
        p, LlmErrorCode.SERVICE_UNAVAILABLE.code(), cohortParams(p, exception.courseCohortId(), "courses"));
  }

  private static Map<String, Object> cohortParams(
      ProblemDetail problem, UUID cohortId, String dependency) {
    Map<String, Object> params = new LinkedHashMap<>();
    if (cohortId != null) {
      problem.setProperty("course_cohort_id", cohortId.toString());
      params.put("courseCohortId", cohortId.toString());
    }
    if (dependency != null) {
      params.put("dependency", dependency);
    }
    return params;
  }

  /** Nombre o URL repetidos en el mismo alcance: 409 con el campo a marcar.
   * @param exception conflicto con el campo del formulario.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409. */
  @ExceptionHandler(CredentialConflictException.class)
  ProblemDetail credentialConflict(
      CredentialConflictException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_CREDENTIAL_DUPLICATED,
            Map.of(PROP_FIELD, exception.field()),
            request);
    p.setProperty(PROP_ERROR, "credential_duplicated");
    p.setProperty(PROP_FIELD, exception.field());
    return p;
  }

  /** Proveedor o modelo en uso: 409 con las funciones que lo usan.
   * @param exception uso que impide quitarlo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409. */
  @ExceptionHandler(CredentialInUseException.class)
  ProblemDetail credentialInUse(
      CredentialInUseException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_CREDENTIAL_IN_USE,
            Map.of("usages", exception.usages()),
            request);
    p.setProperty(PROP_ERROR, "credential_in_use");
    p.setProperty("usages", exception.usages());
    return p;
  }

  /** El proveedor ya tiene sus 3 modelos: 409.
   * @param exception límite alcanzado.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 409. */
  @ExceptionHandler(ModelLimitException.class)
  ProblemDetail modelLimit(
      ModelLimitException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_MODEL_LIMIT_REACHED,
            request);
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
    ProblemDetail p = problem(HttpStatus.BAD_REQUEST, exception.getMessage(),
        LlmErrorCode.VALIDATION_ERROR, Map.of(PROP_FIELD, exception.field()), request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_FIELD, exception.field());
    return p;
  }

  /** El Vault no respondió: 503 sin detalle interno; no se guardó nada (ADR-027 §11).
   * @param exception falla del almacén de claves.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 503. */
  @ExceptionHandler(SecretStoreUnavailableException.class)
  ProblemDetail secretStoreUnavailable(
      SecretStoreUnavailableException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            exception.getMessage(),
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, "vault"),
            request);
    p.setProperty(PROP_ERROR, "secret_store_unavailable");
    return p;
  }

  @ExceptionHandler(ProviderUnavailableException.class)
  ProblemDetail providerUnavailable(
      ProviderUnavailableException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            exception.getMessage(),
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, DEPENDENCY_LLM_PROVIDER),
            request);
    p.setProperty(PROP_ERROR, "provider_unavailable");
    return p;
  }

  /** El modelo no pudo atender la llamada: 503 con un texto fijo, el mensaje de
   * la excepción puede nombrar configuración interna y solo va al log.
   * @param exception falla del despliegue, la credencial o el proveedor.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 503. */
  @ExceptionHandler(ModelUnavailableException.class)
  ProblemDetail modelUnavailable(
      ModelUnavailableException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "El modelo de IA no está disponible en este momento. Intentá de nuevo más tarde.",
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, DEPENDENCY_LLM_PROVIDER),
            request);
    p.setProperty(PROP_ERROR, "provider_unavailable");
    return p;
  }

  /** La función de embeddings no tiene un modelo utilizable: 503 con un texto
   * fijo, sin el mensaje de la excepción.
   * @param exception embeddings sin modelo, deshabilitados o sin despliegue.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 503. */
  @ExceptionHandler(EmbeddingConfigurationException.class)
  ProblemDetail embeddingUnavailable(
      EmbeddingConfigurationException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "La búsqueda semántica no está disponible en este momento. Intentá de nuevo más tarde.",
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, DEPENDENCY_LLM_PROVIDER),
            request);
    p.setProperty(PROP_ERROR, "embedding_unavailable");
    return p;
  }

  /** Entrada inválida del proveedor es 422 (cliente); caído/5xx es 503 — sin
   * esto salía 500 genérico, ocultando la causa.
   * @param exception excepción lanzada por el adaptador del proveedor.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 422 o 503 según el código. */
  @ExceptionHandler(ProviderException.class)
  ProblemDetail providerFailure(
      ProviderException exception,
      HttpServletRequest request) {
    boolean capacity = Integer.valueOf(HttpStatus.TOO_MANY_REQUESTS.value()).equals(exception.metadata().httpStatus())
        || "PROVIDER_HTTP_429".equals(exception.code()) || exception.metadata().economicExhausted();
    HttpStatus status = capacity ? HttpStatus.SERVICE_UNAVAILABLE : providerStatus(exception.code());
    String providerCode = publicProviderCode(exception.code());
    boolean rejected = status == HttpStatus.UNPROCESSABLE_ENTITY;
    boolean secretStoreUnavailable = SECRET_STORE_UNAVAILABLE.equals(exception.code());
    LlmErrorCode code = rejected ? LlmErrorCode.LLM_PROVIDER_REJECTED : LlmErrorCode.SERVICE_UNAVAILABLE;
    Map<String, Object> params = providerFailureParams(rejected, secretStoreUnavailable, providerCode);
    String detail = secretStoreUnavailable
        ? "El almacén de claves no está disponible."
        : rejected ? "El proveedor no aceptó la configuración o la solicitud de IA."
            : "El proveedor de IA no está disponible en este momento.";
    ProblemDetail p = problem(status, detail, code, params, request);
    p.setProperty(PROP_ERROR, secretStoreUnavailable
        ? "secret_store_unavailable"
        : rejected ? ERROR_VALIDATION : "provider_unavailable");
    p.setProperty("provider_code", providerCode);
    return p;
  }

  private static Map<String, Object> providerFailureParams(boolean rejected, boolean secretStoreUnavailable,
      String providerCode) {
    Map<String, Object> params = new LinkedHashMap<>();
    if (!rejected) {
      params.put(PARAM_DEPENDENCY, secretStoreUnavailable ? "storage" : DEPENDENCY_LLM_PROVIDER);
    }
    if (providerCode != null) {
      params.put("providerCode", providerCode);
    }
    return params;
  }

  private static String publicProviderCode(String code) {
    if (code == null || code.matches("PROVIDER_HTTP_[45][0-9]{2}")) {
      return code;
    }
    return switch (code) {
      case "INVALID_PROVIDER", "PROVIDER_NOT_INSTALLED", "INVALID_CONFIGURATION", "INVALID_CREDENTIAL",
          "PROVIDER_AUTHENTICATION_FAILED", "PROVIDER_INVALID_REQUEST", "PROVIDER_MODEL_NOT_FOUND",
          "PROVIDER_INVOCATION_FAILED", SECRET_STORE_UNAVAILABLE -> code;
      default -> "PROVIDER_FAILURE";
    };
  }

  /** Un cambio del corpus de moderación rompe una regla de negocio: 422. El
   * mensaje es fijo y nunca incluye el texto de un mensaje.
   * @param exception regla incumplida.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 422 y el código de la regla. */
  @ExceptionHandler(CorpusRuleViolation.class)
  ProblemDetail corpusRuleViolation(
      CorpusRuleViolation exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getMessage(),
            LlmErrorCode.moderation(exception.code()),
            request);
    p.setProperty(PROP_ERROR, exception.code());
    return p;
  }

  /** Un pedido sobre la política de moderación rompe una regla: 422, 404 o 409.
   * @param exception regla incumplida.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con el estado de su tipo y el código de la regla. */
  @ExceptionHandler(PolicyRuleViolation.class)
  ProblemDetail policyRuleViolation(
      PolicyRuleViolation exception,
      HttpServletRequest request) {
    HttpStatus status = switch (exception.kind()) {
      case INVALID -> HttpStatus.UNPROCESSABLE_ENTITY;
      case NOT_FOUND -> HttpStatus.NOT_FOUND;
      case CONFLICT -> HttpStatus.CONFLICT;
    };
    ProblemDetail p =
        problem(status, exception.getMessage(), LlmErrorCode.moderation(exception.code()), request);
    p.setProperty(PROP_ERROR, exception.code());
    exception.extras().forEach(p::setProperty);
    if (!exception.extras().isEmpty()) {
      p.setProperty(ProblemDetailsFactory.PARAMS, exception.extras());
    }
    return p;
  }

  /** Caso del corpus de moderación inexistente: 404.
   * @param exception caso pedido.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 404. */
  @ExceptionHandler(CorpusCaseNotFoundException.class)
  ProblemDetail corpusCaseNotFound(
      CorpusCaseNotFoundException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(HttpStatus.NOT_FOUND, exception.getMessage(), LlmErrorCode.NOT_FOUND, request);
    p.setProperty(PROP_ERROR, "not_found");
    return p;
  }

  @ExceptionHandler(ResponseStatusException.class)
  ProblemDetail statusException(ResponseStatusException exception, HttpServletRequest request) {
    if (CALIBRATION_RESOURCE_NOT_FOUND.equals(exception.getReason())) {
      return calibrationResourceNotFound(
          HttpStatus.valueOf(exception.getStatusCode().value()), request);
    }
    HttpStatus status = HttpStatus.valueOf(exception.getStatusCode().value());
    ProblemDetail p =
        problem(status, exception.getReason(), genericCode(status), request);
    if (status == HttpStatus.FORBIDDEN) {
      p.setProperty(PROP_ERROR, "forbidden");
    } else if (status == HttpStatus.BAD_REQUEST) {
      p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    }
    return p;
  }

  /** Límite de operaciones sobre la key del alumno.
   * @param exception límite alcanzado
   * @param request petición HTTP en curso
   * @return problema 429 con la cabecera Retry-After */
  @ExceptionHandler(StudentKeyRateLimitException.class)
  ResponseEntity<ProblemDetail> studentKeyRateLimited(
      StudentKeyRateLimitException exception, HttpServletRequest request) {
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(exception.retryAfter()))
        .body(ProblemDetailsFactory.coded(exception, request));
  }

  /** Límite de interacciones del cuaderno: 429 con Retry-After.
   * @param exception límite alcanzado
   * @param request petición HTTP en curso
   * @return problema 429 con cuándo se restablece */
  @ExceptionHandler(InteractionLimitReachedException.class)
  ResponseEntity<ProblemDetail> interactionLimitReached(
      InteractionLimitReachedException exception, HttpServletRequest request) {
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(exception.retryAfter()))
        .body(ProblemDetailsFactory.coded(exception, request));
  }

  /** Falla con código del catálogo: el estado sale del código o del override.
   * Un código desconocido nunca expone su mensaje y responde 500.
   * @param exception falla codificada.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @param response respuesta HTTP en curso.
   * @return problema RFC 9457 con el código, params y errors de la falla. */
  @ExceptionHandler(CodedException.class)
  ProblemDetail codedException(
      CodedException exception, HttpServletRequest request, HttpServletResponse response) {
    ProblemDetail problem = codedException(exception, request);
    if (LlmErrorCode.LLM_TEACHER_KEY_UNAVAILABLE.code().equals(exception.code())) {
      response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(teacherKeyRetryAfter(exception)));
    }
    return problem;
  }

  /** Segundos de espera de la key del docente: los que trae la falla o un
   * valor por defecto si faltan o no son válidos.
   * @param exception falla {@code LLM_TEACHER_KEY_UNAVAILABLE}
   * @return segundos para el {@code Retry-After}, siempre positivos */
  private static long teacherKeyRetryAfter(CodedException exception) {
    Object declared = exception.params().get("retryAfterSeconds");
    if (declared instanceof Number seconds && seconds.longValue() > 0) {
      return seconds.longValue();
    }
    return TEACHER_KEY_RETRY_AFTER_SECONDS;
  }

  ProblemDetail codedException(CodedException exception, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetailsFactory.coded(exception, request);
    if (LlmErrorCode.LLM_MODEL_NOT_ASSIGNED.code().equals(exception.code())) {
      markModelNotAssigned(problem);
    }
    if (CALIBRATION_TOKEN_CODES.contains(exception.code())
        && CatalogCodes.calibrationConflictDetail().equals(exception.getMessage())) {
      problem.setType(CalibrationProblemDetails.type(exception.code()));
      problem.getProperties().remove(PROP_ERROR);
    }
    // Sin detail ni params: solo qué código se devolvió y dónde.
    logger.info("event=problem_response code={} status={} method={} path={}", problem.getProperties().get("code"),
        problem.getStatus(), request.getMethod(), request.getRequestURI());
    return problem;
  }

  /** @param failure incompatible legacy total command
   * @param request incoming correlation
   * @return safe conflict without source identities */
  @ExceptionHandler(EconomicContractUpgradeRequired.class)
  ProblemDetail economicContractUpgrade(EconomicContractUpgradeRequired failure, HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.CONFLICT, failure.getMessage(),
        "economic_contract_upgrade_required", request);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail validationException(
      MethodArgumentNotValidException exception,
      HttpServletRequest request) {
    List<Map<String, Object>> errors = new ArrayList<>();
    for (FieldError fieldError : exception.getBindingResult().getFieldErrors()) {
      errors.add(
          ProblemDetailsFactory.validationError(
              fieldError.getField(), validationCode(fieldError)));
    }
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Los datos enviados no son válidos o contienen campos obligatorios ausentes.",
            LlmErrorCode.VALIDATION_ERROR,
            Map.of(),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(ProblemDetailsFactory.ERRORS, errors);
    return p;
  }

  /** Cuerpo ausente o JSON mal formado: sin esto Spring respondía su JSON
   * por defecto en vez de problem+json. El detalle es fijo para no exponer
   * el mensaje interno del parser.
   * @param exception error de lectura del cuerpo.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 400. */
  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail unreadableBody(
      HttpMessageNotReadableException exception,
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
            LlmErrorCode.BAD_REQUEST,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Header obligatorio ausente (p. ej. {@code Idempotency-Key}).
   * @param exception error con el nombre del header faltante.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 400. */
  @ExceptionHandler(MissingRequestHeaderException.class)
  ProblemDetail missingHeader(
      MissingRequestHeaderException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Falta el header obligatorio " + exception.getHeaderName() + ".",
            LlmErrorCode.BAD_REQUEST,
            Map.of("header", exception.getHeaderName()),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Header, parámetro o variable de ruta con formato inválido (p. ej. un
   * {@code Idempotency-Key} que no es UUID).
   * @param exception error de conversión con el nombre del argumento.
   * @param request petición HTTP en curso, usada para propagar el request id.
   * @return problema RFC 9457 con estado 400. */
  @ExceptionHandler(
      MethodArgumentTypeMismatchException.class)
  ProblemDetail argumentTypeMismatch(
      MethodArgumentTypeMismatchException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "El valor de " + exception.getName() + " no tiene un formato válido.",
            LlmErrorCode.BAD_REQUEST,
            Map.of("parameter", exception.getName()),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Ruta inexistente: 404 en problem+json en vez del JSON por defecto de Boot.
   * @param exception ruta pedida.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con código {@code ROUTE_NOT_FOUND}. */
  @ExceptionHandler(NoResourceFoundException.class)
  ProblemDetail routeNotFound(
      NoResourceFoundException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        "La ruta solicitada no existe.",
        LlmErrorCode.ROUTE_NOT_FOUND,
        request);
  }

  /** Ruta inexistente (sin recurso estático): 404 problem+json.
   * @param exception ruta pedida.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con código {@code ROUTE_NOT_FOUND}. */
  @ExceptionHandler(NoHandlerFoundException.class)
  ProblemDetail noHandlerFound(
      NoHandlerFoundException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        "La ruta solicitada no existe.",
        LlmErrorCode.ROUTE_NOT_FOUND,
        request);
  }

  /** Método HTTP no soportado por la ruta: 405.
   * @param exception método rechazado.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code METHOD_NOT_ALLOWED}. */
  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  ProblemDetail methodNotAllowed(
      HttpRequestMethodNotSupportedException exception,
      HttpServletRequest request) {
    Map<String, Object> params = new LinkedHashMap<>();
    params.put("method", exception.getMethod());
    if (exception.getSupportedHttpMethods() != null) {
      params.put(
          "allowed",
          exception.getSupportedHttpMethods().stream().map(Object::toString).toList());
    }
    return problem(
        HttpStatus.METHOD_NOT_ALLOWED,
        "El método HTTP no está soportado para esta ruta.",
        LlmErrorCode.METHOD_NOT_ALLOWED,
        params,
        request);
  }

  /** Media type no soportado en el cuerpo: 415.
   * @param exception media type rechazado.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code UNSUPPORTED_MEDIA_TYPE}. */
  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  ProblemDetail unsupportedMediaType(
      HttpMediaTypeNotSupportedException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "El formato del cuerpo no está soportado.",
        LlmErrorCode.UNSUPPORTED_MEDIA_TYPE,
        request);
  }

  /** Representación no aceptable: 406.
   * @param exception media type no negociable.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code NOT_ACCEPTABLE}. */
  @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
  ProblemDetail notAcceptable(
      HttpMediaTypeNotAcceptableException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_ACCEPTABLE,
        "No se puede producir una representación aceptable.",
        LlmErrorCode.NOT_ACCEPTABLE,
        request);
  }

  /** Parámetro de query obligatorio ausente: 400.
   * @param exception parámetro faltante.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code BAD_REQUEST}. */
  @ExceptionHandler(MissingServletRequestParameterException.class)
  ProblemDetail missingParameter(
      MissingServletRequestParameterException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Falta el parámetro obligatorio " + exception.getParameterName() + ".",
            LlmErrorCode.BAD_REQUEST,
            Map.of("parameter", exception.getParameterName()),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  /** Validación de parámetros de método (path/query): 400.
   * @param exception validación fallida.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code VALIDATION_ERROR}. */
  @ExceptionHandler(
      HandlerMethodValidationException.class)
  ProblemDetail methodValidation(
      HandlerMethodValidationException exception,
      HttpServletRequest request) {
    List<Map<String, Object>> errors = new ArrayList<>();
    exception.getAllValidationResults().forEach(result ->
        result.getResolvableErrors().forEach(error -> {
          String field = result.getMethodParameter().getParameterName();
          errors.add(
              ProblemDetailsFactory.validationError(
                  field == null ? "parameter" : field, LlmErrorCode.VALIDATION_INVALID_VALUE));
        }));
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "Los parámetros enviados no son válidos.",
            LlmErrorCode.VALIDATION_ERROR,
            Map.of(),
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(ProblemDetailsFactory.ERRORS, errors);
    return p;
  }

  /** Acceso denegado por seguridad de método ({@code @PreAuthorize}): 403.
   * @param exception autorización rechazada.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code FORBIDDEN}. */
  @ExceptionHandler(AccessDeniedException.class)
  ProblemDetail accessDenied(
      AccessDeniedException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.FORBIDDEN,
        "No tenés permiso para esta operación.",
        LlmErrorCode.FORBIDDEN,
        request);
  }

  /** Identidad no validada por seguridad de método: 401.
   * @param exception autenticación rechazada.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código {@code UNAUTHENTICATED}. */
  @ExceptionHandler(AuthenticationException.class)
  ProblemDetail unauthenticated(
      AuthenticationException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.UNAUTHORIZED,
        "Se requiere una sesión válida.",
        LlmErrorCode.UNAUTHENTICATED,
        request);
  }

  @ExceptionHandler(InvalidDocumentSourceException.class)
  ProblemDetail invalidDocumentSource(
      InvalidDocumentSourceException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getMessage(),
            LlmErrorCode.LLM_RAG_INVALID_SOURCE_FILE,
            request);
    p.setProperty(PROP_ERROR, "invalid_source_file");
    return p;
  }

  @ExceptionHandler(RagDocumentNotFoundException.class)
  ProblemDetail ragDocumentNotFound(
      RagDocumentNotFoundException exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        exception.getMessage(),
        LlmErrorCode.LLM_RAG_DOCUMENT_NOT_FOUND,
        request);
  }

  @ExceptionHandler(RagDocumentActivationException.class)
  ProblemDetail ragDocumentCannotBeActivated(
      RagDocumentActivationException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            LlmErrorCode.LLM_RAG_DOCUMENT_CANNOT_BE_ACTIVATED,
            request);
    p.setProperty(PROP_ERROR, "document_cannot_be_activated");
    return p;
  }

  // Transición de versión que la máquina de estados no autoriza (#3984): 409
  // con
  // el mismo código que el resto de los rechazos de activación.
  @ExceptionHandler(
      InvalidMaterialVersionTransitionException.class)
  ProblemDetail invalidVersionTransition(
      InvalidMaterialVersionTransitionException exception,
      HttpServletRequest request) {
    boolean activation =
        exception.to() == MaterialVersionState.ACTIVE;
    LlmErrorCode code = activation
        ? LlmErrorCode.LLM_RAG_DOCUMENT_CANNOT_BE_ACTIVATED
        : LlmErrorCode.LLM_RAG_INVALID_VERSION_TRANSITION;
    Map<String, Object> versionParams = new LinkedHashMap<>();
    if (stateTag(exception.from()) != null) {
      versionParams.put("fromState", stateTag(exception.from()));
    }
    if (stateTag(exception.to()) != null) {
      versionParams.put("toState", stateTag(exception.to()));
    }
    ProblemDetail p =
        problem(
            HttpStatus.CONFLICT,
            exception.getMessage(),
            code,
            versionParams,
            request);
    p.setProperty(
        PROP_ERROR, activation ? "document_cannot_be_activated" : "invalid_version_transition");
    p.setProperty("from_state", stateTag(exception.from()));
    p.setProperty("to_state", stateTag(exception.to()));
    return p;
  }

  private static String stateTag(MaterialVersionState state) {
    return state == null ? null : state.name().toLowerCase(Locale.ROOT);
  }

  @ExceptionHandler(EvaluatorSkillsController.UnknownSkillKeyException.class)
  ProblemDetail unknownSkillKey(
      EvaluatorSkillsController.UnknownSkillKeyException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            exception.getMessage(),
            LlmErrorCode.UNKNOWN_SKILL_KEY,
            request);
    p.setProperty(PROP_CODE, LlmErrorCode.UNKNOWN_SKILL_KEY.code());
    return p;
  }

  @ExceptionHandler(OptimisticLockException.class)
  ProblemDetail staleDraft(OptimisticLockException exception, HttpServletRequest request) {
    return problem(
        HttpStatus.CONFLICT, exception.getMessage(), LlmErrorCode.LLM_DRAFT_STALE, request);
  }

  @ExceptionHandler(
      ResourceNotFoundException.class)
  ProblemDetail notFound(
      ResourceNotFoundException exception,
      HttpServletRequest request) {
    if (CALIBRATION_RESOURCE_NOT_FOUND.equals(exception.getMessage())) {
      return calibrationResourceNotFound(HttpStatus.NOT_FOUND, request);
    }
    ProblemDetail p =
        problem(HttpStatus.NOT_FOUND, exception.getMessage(), LlmErrorCode.NOT_FOUND, request);
    p.setProperty(PROP_ERROR, "not_found");
    return p;
  }

  @ExceptionHandler(OrganizationScopeUnavailableException.class)
  ProblemDetail organizationScopeUnavailable(
      OrganizationScopeUnavailableException exception, HttpServletRequest request) {
    ProblemDetail problem =
        problem(HttpStatus.NOT_FOUND, "El recurso solicitado no está disponible", request);
    problem.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return problem;
  }

  /** La cohorte no tiene casos de prueba activos para el benchmark: 400.
   * @param exception ausencia de casos
   * @param request petición HTTP en curso
   * @return problema RFC 9457 con el código {@code no_benchmark_cases} */
  @ExceptionHandler(RagBenchmarkService.NoBenchmarkCasesException.class)
  ProblemDetail noBenchmarkCases(
      RagBenchmarkService.NoBenchmarkCasesException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            exception.getMessage(),
            LlmErrorCode.LLM_BENCHMARK_NO_CASES,
            request);
    p.setProperty(PROP_ERROR, "no_benchmark_cases");
    return p;
  }

  /** La cohorte no tiene documentos activos para el benchmark: 400.
   * @param exception ausencia de documentos
   * @param request petición HTTP en curso
   * @return problema RFC 9457 con el código {@code no_active_documents} */
  @ExceptionHandler(RagBenchmarkService.NoActiveDocumentsException.class)
  ProblemDetail noActiveDocuments(
      RagBenchmarkService.NoActiveDocumentsException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            exception.getMessage(),
            LlmErrorCode.LLM_BENCHMARK_NO_ACTIVE_DOCUMENTS,
            request);
    p.setProperty(PROP_ERROR, "no_active_documents");
    return p;
  }

  /** La vectorización del benchmark falló: 503, la corrida no se falsea.
   * @param exception falla de embeddings
   * @param request petición HTTP en curso
   * @return problema RFC 9457 con el código {@code embedding_unavailable} */
  @ExceptionHandler(RagBenchmarkService.BenchmarkEmbeddingException.class)
  ProblemDetail benchmarkEmbedding(
      RagBenchmarkService.BenchmarkEmbeddingException exception, HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            exception.getMessage(),
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, "llm"),
            request);
    p.setProperty(PROP_ERROR, "embedding_unavailable");
    return p;
  }

  /** Falla de almacenamiento limitada a model assignments: 503 sin causa JDBC.
   * @param exception falla de persistencia administrativa.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 seguro. */
  @ExceptionHandler(ModelAssignmentPersistenceException.class)
  ProblemDetail modelAssignmentPersistence(
      ModelAssignmentPersistenceException exception, HttpServletRequest request) {
    logger.warn("Model assignment storage failure on {}", request.getRequestURI(), exception.getCause());
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "No se pudo administrar la configuración de modelos",
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of(PARAM_DEPENDENCY, "storage"),
            request);
    p.setProperty(PROP_ERROR, "model_assignment_unavailable");
    return p;
  }

  /** La función no tiene modelo asignado: 503 propio, separado del de storage.
   * Es un estado de configuración y queda como WARN, sin stacktrace.
   * @param exception función sin asignación.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con {@code error: model_not_assigned}. */
  @ExceptionHandler(FunctionModelNotAssignedException.class)
  ProblemDetail modelNotAssigned(
      FunctionModelNotAssignedException exception, HttpServletRequest request) {
    logger.warn("Función sin modelo asignado: {}", exception.function());
    ProblemDetail p =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "La función no tiene modelo asignado",
            LlmErrorCode.LLM_MODEL_NOT_ASSIGNED,
            Map.of(PROP_FUNCTION, exception.function().name()),
            request);
    return markModelNotAssigned(p);
  }

  /** Marca el problema como "función sin modelo asignado", tanto en el handler
   * dedicado como en el 404 de la cadena de candidatos.
   * @param problem problema RFC 9457 ya construido.
   * @return el mismo problema con la extensión {@code error}. */
  private static ProblemDetail markModelNotAssigned(ProblemDetail problem) {
    problem.setProperty(PROP_ERROR, ERROR_MODEL_NOT_ASSIGNED);
    return problem;
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail invalidData(DataIntegrityViolationException exception, HttpServletRequest request) {
    String cause = exception.getMostSpecificCause().getMessage();
    logger.warn("Data integrity error while handling {} [failureType={}]",
        request.getRequestURI(), exception.getMostSpecificCause().getClass().getSimpleName());
    String detail;
    LlmErrorCode code;
    if (cause != null && cause.contains("golden_set_cases_reference_scores_check")) {
      code = LlmErrorCode.LLM_GOLDEN_SET_REFERENCE_SCORES_INVALID;
      detail =
          "No se pudo copiar la versión porque uno de sus casos tiene puntajes de referencia"
              + " incompatibles. Editá o recreá el caso y volvé a publicar.";
    } else if (cause != null && cause.contains("idx_rag_bm_cases_cohort_query")) {
      code = LlmErrorCode.LLM_BENCHMARK_CASE_DUPLICATE;
      detail = "Ya existe un caso de benchmark con esa consulta para la cohorte.";
    } else if (cause != null
        && cause.contains("model_deployments_adapter_id_model_id_model_version_key")) {
      code = LlmErrorCode.LLM_MODEL_DEPLOYMENT_DUPLICATE;
      detail =
          "Ese modelo ya existe. Se reutilizará al asignarlo a una tarjeta; volvé a intentar.";
    } else {
      code = LlmErrorCode.CONFLICT;
      detail =
          "Los datos no cumplen el formato requerido; revisá los puntajes y campos obligatorios.";
    }
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, detail, code, request);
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

  private static List<Map<String, Object>> generationErrors(
      List<GenerationViolation> details) {
    List<Map<String, Object>> errors = new ArrayList<>();
    for (GenerationViolation detail : details) {
      errors.add(generationError(detail));
    }
    return errors;
  }

  private static Map<String, Object> generationError(
      GenerationViolation detail) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put(PROP_FIELD, detail.field());
    entry.put(ProblemDetailsFactory.CODE, detail.code());
    entry.put(ProblemDetailsFactory.PARAMS, detail.params());
    return entry;
  }

  private static LlmErrorCode validationCode(FieldError fieldError) {
    String code = fieldError.getCode();
    if (code == null) {
      return LlmErrorCode.VALIDATION_INVALID_VALUE;
    }
    return switch (code) {
      case "NotNull", "NotBlank", "NotEmpty" -> LlmErrorCode.VALIDATION_REQUIRED;
      case "Size" -> LlmErrorCode.VALIDATION_OUT_OF_RANGE;
      case "Min", "Max", "DecimalMin", "DecimalMax", "Positive", "PositiveOrZero",
              "Negative", "NegativeOrZero", "Range" -> LlmErrorCode.VALIDATION_OUT_OF_RANGE;
      case "Pattern", "Email" -> LlmErrorCode.VALIDATION_INVALID_FORMAT;
      default -> LlmErrorCode.VALIDATION_INVALID_VALUE;
    };
  }

  private static LlmErrorCode genericCode(HttpStatus status) {
    return switch (status) {
      case UNAUTHORIZED -> LlmErrorCode.UNAUTHENTICATED;
      case FORBIDDEN -> LlmErrorCode.FORBIDDEN;
      case NOT_FOUND -> LlmErrorCode.NOT_FOUND;
      case BAD_REQUEST -> LlmErrorCode.VALIDATION_ERROR;
      case CONFLICT -> LlmErrorCode.CONFLICT;
      case PAYLOAD_TOO_LARGE -> LlmErrorCode.PAYLOAD_TOO_LARGE;
      case TOO_MANY_REQUESTS -> LlmErrorCode.RATE_LIMITED;
      case SERVICE_UNAVAILABLE -> LlmErrorCode.SERVICE_UNAVAILABLE;
      case BAD_GATEWAY -> LlmErrorCode.BAD_GATEWAY;
      case GATEWAY_TIMEOUT -> LlmErrorCode.TIMEOUT;
      case METHOD_NOT_ALLOWED -> LlmErrorCode.METHOD_NOT_ALLOWED;
      case UNSUPPORTED_MEDIA_TYPE -> LlmErrorCode.UNSUPPORTED_MEDIA_TYPE;
      default -> status.is5xxServerError()
          ? LlmErrorCode.INTERNAL_ERROR : LlmErrorCode.VALIDATION_ERROR;
    };
  }

  private ProblemDetail problem(HttpStatus status, String detail, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    ProblemDetailsFactory.addCorrelation(problem, request);
    return problem;
  }

  private ProblemDetail problem(
      HttpStatus status, String detail, LlmErrorCode code, HttpServletRequest request) {
    return ProblemDetailsFactory.decorate(problem(status, detail, request), code.code());
  }

  private ProblemDetail problem(
      HttpStatus status, String detail, LlmErrorCode code, Map<String, Object> params,
      HttpServletRequest request) {
    return ProblemDetailsFactory.decorate(problem(status, detail, request), code.code(), params);
  }

  private ProblemDetail calibrationResourceNotFound(HttpStatus status, HttpServletRequest request) {
    ProblemDetail p = problem(status, "El recurso solicitado no está disponible", request);
    p.setTitle("Recurso no disponible");
    p.setProperty(PROP_CODE, CALIBRATION_RESOURCE_NOT_FOUND);
    p.setProperty(PROP_ERROR, ERROR_NOT_FOUND);
    return ProblemDetailsFactory.decorate(p, CALIBRATION_RESOURCE_NOT_FOUND);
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
    return ProblemDetailsFactory.decorate(result, code);
  }

  @ExceptionHandler(
      CalibrationManualVerificationController.CalibrationVerificationNotFoundException.class)
  ProblemDetail calibrationVerificationNotFound(
      CalibrationManualVerificationController.CalibrationVerificationNotFoundException exception,
      HttpServletRequest request) {
    return calibrationResourceNotFound(HttpStatus.NOT_FOUND, request);
  }

  @ExceptionHandler(
      EvaluationPresetService.SnapshotSizeException
          .class)
  ResponseEntity<ProblemDetail> presetSnapshotTooLarge(
      EvaluationPresetService.SnapshotSizeException
          exception,
      HttpServletRequest request) {
    return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
        .body(
            problem(
                HttpStatus.PAYLOAD_TOO_LARGE,
                exception.getMessage(),
                LlmErrorCode.PAYLOAD_TOO_LARGE,
                request));
  }

  @ExceptionHandler(
      EvaluationPresetService
          .InvalidPresetVisibilityException.class)
  ProblemDetail invalidPresetVisibility(
      EvaluationPresetService
              .InvalidPresetVisibilityException
          exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            exception.getMessage(),
            LlmErrorCode.VALIDATION_ERROR,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    return p;
  }

  @ExceptionHandler(
      EvaluationPresetService
          .CourseVisibilityException.class)
  ProblemDetail presetCourseForbidden(
      EvaluationPresetService
              .CourseVisibilityException
          exception,
      HttpServletRequest request) {
    return problem(
        HttpStatus.FORBIDDEN, exception.getMessage(), LlmErrorCode.FORBIDDEN, request);
  }

  @ExceptionHandler(
      CalibrationLifecycleService
          .CalibrationOperationNotAllowedException.class)
  ProblemDetail calibrationOperationNotAllowed(
      CalibrationLifecycleService
              .CalibrationOperationNotAllowedException
          exception,
      HttpServletRequest request) {
    ProblemDetail detail =
        problem(
            HttpStatus.FORBIDDEN,
            exception.getMessage(),
            LlmErrorCode.CALIBRATION_OPERATION_NOT_ALLOWED,
            request);
    detail.setProperty(PROP_ERROR, "CALIBRATION_OPERATION_NOT_ALLOWED");
    return detail;
  }

  /** Mapea un golden set derivado incompleto sin exponer los casos.
   * @param exception derivación incompleta.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 seguro. */
  @ExceptionHandler(
      GoldenSetIncompleteException.class)
  ProblemDetail incompleteDerivedGoldenSet(
      GoldenSetIncompleteException exception,
      HttpServletRequest request) {
    ProblemDetail p =
        problem(
            HttpStatus.BAD_REQUEST,
            "CALIBRATION_GOLDEN_SET_INCOMPLETE",
            LlmErrorCode.CALIBRATION_GOLDEN_SET_INCOMPLETE,
            request);
    p.setProperty(PROP_ERROR, ERROR_VALIDATION);
    p.setProperty(PROP_CODE, "CALIBRATION_GOLDEN_SET_INCOMPLETE");
    p.setProperty("missing_references", exception.missingCount());
    return p;
  }

  /** Mapea los errores de cuota y de cancelación de calibración a problemas estables.
   * @param exception falla de la aplicación.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457. */
  @ExceptionHandler({
    CalibrationCancellationUnsupportedException
        .class,
    CalibrationBudgetExceededException.class
  })
  ProblemDetail calibrationOperationFailure(RuntimeException exception, HttpServletRequest request) {
    String code = exception.getMessage();
    boolean unsupported = "CALIBRATION_CANCELLATION_UNSUPPORTED".equals(code);
    HttpStatus status = unsupported ? HttpStatus.CONFLICT : HttpStatus.PAYLOAD_TOO_LARGE;
    LlmErrorCode errorCode = unsupported
        ? LlmErrorCode.CALIBRATION_CANCELLATION_UNSUPPORTED
        : LlmErrorCode.CALIBRATION_BUDGET_EXCEEDED;
    ProblemDetail result =
        problem(status, "La operación de calibración no pudo completarse.", request);
    result.setProperty(PROP_CODE, code);
    result.setType(CalibrationProblemDetails.type(code));
    return ProblemDetailsFactory.decorate(result, errorCode.code());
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
    return ProblemDetailsFactory.decorate(result, code);
  }

  /** Expone como 409 al perdedor de una activación concurrente.
   * @param request petición HTTP en curso.
   * @return problema RFC 9457 con el código estable de conflicto. */
  @ExceptionHandler(
      CalibrationActivationConflictException
          .class)
  ProblemDetail calibrationActivationConflict(HttpServletRequest request) {
    ProblemDetail result = problem(HttpStatus.CONFLICT, "La calibración ya fue activada", request);
    result.setProperty(PROP_CODE, "CALIBRATION_ACTIVATION_CONFLICT");
    return ProblemDetailsFactory.decorate(result, "CALIBRATION_ACTIVATION_CONFLICT");
  }

  /** Expone una política no configurada como conflicto de dominio.
   * @param request petición HTTP en curso
   * @return problema RFC 9457 del conflicto */
  @ExceptionHandler(
      CalibrationPolicyNotConfiguredException.class)
  ProblemDetail calibrationPolicyNotConfigured(HttpServletRequest request) {
    ProblemDetail result =
        problem(HttpStatus.CONFLICT, "Política de calibración no configurada", request);
    result.setProperty(PROP_CODE, "CALIBRATION_POLICY_NOT_CONFIGURED");
    return ProblemDetailsFactory.decorate(result, "CALIBRATION_POLICY_NOT_CONFIGURED");
  }

  /** Expone como 409 el conflicto de revisión de un borrador.
   * @param request petición HTTP en curso
   * @return problema RFC 9457 del borrador */
  @ExceptionHandler(
      CalibrationDraftRevisionConflictException.class)
  ProblemDetail calibrationDraftRevisionConflict(HttpServletRequest request) {
    ProblemDetail result = problem(HttpStatus.CONFLICT, "La revisión del borrador cambió", request);
    result.setProperty(PROP_CODE, "CALIBRATION_DRAFT_REVISION_CONFLICT");
    return ProblemDetailsFactory.decorate(result, "CALIBRATION_DRAFT_REVISION_CONFLICT");
  }
}
