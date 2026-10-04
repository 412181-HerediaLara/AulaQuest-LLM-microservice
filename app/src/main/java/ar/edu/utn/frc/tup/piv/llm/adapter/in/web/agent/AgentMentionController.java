package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import jakarta.validation.Valid;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Controlador REST para el endpoint de menciones al @agente (HU LLM-S18-H01 ·
 * T1). Responde en POST /api/llm/v1/agent/mentions y
 * ${app.api.private-path}/v1/agent/mentions. */
@RestController
public class AgentMentionController {

  /** Servicio que resuelve la mención vía RAG; {@code null} en modo. */
  private final AgentMentionService service;

  /** Valida que el rol del remitente pueda mencionar al agente. */
  private final MentionSenderValidator senderValidator;

  /** Corta el hilo si detecta un posible bucle de menciones. */
  private final MentionLoopCircuitBreaker circuitBreaker;

  /** Limpia auto-menciones del texto antes de devolverlo. */
  private final AgentSelfMentionSanitizer sanitizer;

  /** Contrasta el rol declarado con la identidad del Gateway; {@code null}
   * en los constructores de prueba sin contexto de seguridad. */
  private final AgentGatewayAuthorization gatewayAuthorization;

  /** Métricas de menciones por resultado y del disyuntor, por curso. */
  private final AgentMentionMetrics metrics;

  /** Habilitación del agente por curso (#4050); {@code null} en los
   * constructores de prueba, que atienden todos los cursos. */
  private final AgentEnablementService enablement;

  /** @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param gatewayAuthorizationParam contrasta el rol con el Gateway (#4060)
   * @param metricsParam métricas de menciones y del disyuntor (#4051, #4058)
   * @param enablementParam habilitación del agente por curso (#4050) */
  @Autowired
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      AgentGatewayAuthorization gatewayAuthorizationParam,
      AgentMentionMetrics metricsParam,
      AgentEnablementService enablementParam) {
    this.service = serviceParam;
    this.senderValidator = senderValidatorParam;
    this.circuitBreaker = circuitBreakerParam;
    this.sanitizer = sanitizerParam;
    this.gatewayAuthorization = gatewayAuthorizationParam;
    this.metrics = metricsParam != null ? metricsParam : new AgentMentionMetrics();
    this.enablement = enablementParam;
  }

  /** Construye el controlador sin habilitación por curso.
   * @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param gatewayAuthorizationParam contrasta el rol, o {@code null}
   * @param metricsParam métricas de menciones, o {@code null} */
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      AgentGatewayAuthorization gatewayAuthorizationParam,
      AgentMentionMetrics metricsParam) {
    this(
        serviceParam,
        senderValidatorParam,
        circuitBreakerParam,
        sanitizerParam,
        gatewayAuthorizationParam,
        metricsParam,
        null);
  }

  /** Construye el controlador sin métricas.
   * @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param gatewayAuthorizationParam contrasta el rol, o {@code null} */
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      AgentGatewayAuthorization gatewayAuthorizationParam) {
    this(
        serviceParam,
        senderValidatorParam,
        circuitBreakerParam,
        sanitizerParam,
        gatewayAuthorizationParam,
        null);
  }

  /** Construye el controlador sin contraste de identidad del Gateway.
   * @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes */
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam) {
    this(serviceParam, senderValidatorParam, circuitBreakerParam, sanitizerParam, null, null);
  }

  /** Construye el controlador con validador, circuit breaker y sanitizador por
   * defecto.
   * @param serviceParam servicio que resuelve la mención. */
  public AgentMentionController(AgentMentionService serviceParam) {
    this(
        serviceParam,
        new MentionSenderValidator(),
        new MentionLoopCircuitBreaker(),
        new AgentSelfMentionSanitizer());
  }

  /** Construye el controlador en modo degradado (sin {@link
   * AgentMentionService}).
   * @param senderValidatorParam valida el rol del remitente.
   * @param circuitBreakerParam corta el hilo ante un posible bucle.
   * @param sanitizerParam limpia auto-menciones del texto. */
  public AgentMentionController(
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam) {
    this(null, senderValidatorParam, circuitBreakerParam, sanitizerParam);
  }

  /** Procesa una mención al @agente: valida el rol del remitente, aplica el
   * circuit breaker anti-bucle y, si hay servicio disponible, resuelve la
   * respuesta vía RAG con sus citas.
   * @param request datos de la mención (hilo, remitente, texto, cohorte).
   * @param headers cabeceras HTTP de las que se extrae la identidad
   * @return 200 con la respuesta si se procesó, 204 si el remitente no está */
  @PostMapping({"/api/llm/v1/agent/mentions", "${app.api.private-path:/api/llm}/v1/agent/mentions"})
  public ResponseEntity<?> handleMention(
      @Valid @RequestBody AgentMentionRequest request,
      @RequestHeader(required = false) MultiValueMap<String, String> headers) {

    metrics.recordReceived(request.cohortId());

    // 1. Validación de rol de remitente (LLM-S18-H02 CA2/CA5)
    if (!senderValidator.isAuthorized(request.senderRole())) {
      return discard(AgentMentionMetrics.Outcome.DROPPED_ROLE, request, headers);
    }

    // 1b. El rol declarado debe coincidir con el usuario real del Gateway (#4060)
    if (gatewayAuthorization != null
        && gatewayAuthorization.check(request.senderRole())
            == AgentGatewayAuthorization.Decision.DROP) {
      return discard(AgentMentionMetrics.Outcome.DROPPED_ROLE, request, headers);
    }

    // 1c. Curso sin el agente habilitado: se ignora sin RAG ni modelo (#4050)
    if (enablement != null && !enablement.isEnabled(request.cohortUuid())) {
      return discard(AgentMentionMetrics.Outcome.COURSE_DISABLED, request, headers);
    }

    // 2. Control de bucle por hilo (LLM-S18-H02 CA4)
    var loopResult = circuitBreaker.evaluateMention(request.threadId());
    if (!loopResult.allowed()) {
      recordLoop(loopResult, request, headers);
      ProblemDetail p = ProblemDetail.forStatus(HttpStatus.TOO_MANY_REQUESTS);
      p.setDetail("Posible bucle detectado en el hilo");
      p.setProperty("code", MentionLoopCircuitBreaker.CODE_LOOP_SUSPECTED);
      p.setProperty("thread_id", request.threadId());
      return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(p);
    }

    if (service == null) {
      String clean = sanitizer.sanitizeText(request.text());
      return ResponseEntity.ok(new AgentMentionResponse(clean, Collections.emptyList(), "OK"));
    }

    CallerIdentity actor = extractActor(headers, request.studentId());
    Optional<AgentMentionService.Response> serviceResponse =
        service.processMention(toServiceRequest(request), actor);

    return serviceResponse
        .map(
            res -> {
              List<MentionCitationDto> citations =
                  res.citations().stream()
                      .map(
                          c ->
                              new MentionCitationDto(c.documentName(), c.pageNumber(), c.excerpt()))
                      .toList();
              return ResponseEntity.ok(
                  new AgentMentionResponse(res.replyText(), citations, res.status()));
            })
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  /** Sobrecarga sin cabeceras HTTP (usada en pruebas y llamadas internas).
   * @param request datos de la mención.
   * @return la misma respuesta que la sobrecarga con {@code headers} */
  public ResponseEntity<?> handleMention(AgentMentionRequest request) {
    return handleMention(request, null);
  }

  private void recordLoop(
      MentionLoopCircuitBreaker.EvaluationResult loopResult,
      AgentMentionRequest request,
      MultiValueMap<String, String> headers) {
    if (loopResult.loopSuspected()) {
      metrics.recordLoopSuspected(request.cohortId());
      // Solo la mención que abre el circuito se registra (#4049): las que
      // siguen en un hilo pausado son el mismo bucle y llenarían la tabla.
      logDiscarded(AgentMentionMetrics.Outcome.LOOP_SUSPECTED, request, headers);
    } else {
      metrics.recordLoopRejected(request.cohortId());
    }
  }

  /** Descarta la mención con 204: la cuenta y la registra (#4049, #4051).
   * @param outcome motivo del descarte
   * @param request mención descartada
   * @param headers cabeceras HTTP, o {@code null}
   * @return 204 sin cuerpo */
  private ResponseEntity<?> discard(
      AgentMentionMetrics.Outcome outcome,
      AgentMentionRequest request,
      MultiValueMap<String, String> headers) {
    metrics.recordOutcome(outcome, request.cohortId());
    logDiscarded(outcome, request, headers);
    return ResponseEntity.noContent().build();
  }

  private void logDiscarded(
      AgentMentionMetrics.Outcome outcome,
      AgentMentionRequest request,
      MultiValueMap<String, String> headers) {
    if (service != null) {
      service.logDiscarded(
          toServiceRequest(request), extractActor(headers, request.studentId()), outcome);
    }
  }

  private static AgentMentionService.Request toServiceRequest(AgentMentionRequest request) {
    return new AgentMentionService.Request(
        request.messageId(),
        request.cohortId(),
        request.threadId(),
        request.senderRole(),
        request.studentId(),
        request.text());
  }

  /** Identidad del llamador: servicio y usuario real del Gateway; sin ella,
   * {@code X-User-Id} y por último {@code studentId}.
   * @param headers cabeceras HTTP, o {@code null} si no se propagaron
   * @param studentId id del estudiante remitente, usado como fallback
   * @return identidad resuelta del llamador. */
  private CallerIdentity extractActor(MultiValueMap<String, String> headers, String studentId) {
    String serviceId = gatewayAuthorization != null ? gatewayAuthorization.callerServiceId() : null;
    if (serviceId == null || serviceId.isBlank()) {
      serviceId = "chat-service";
    }
    String delegated = gatewayAuthorization != null ? gatewayAuthorization.delegatedUser() : null;
    if (headers == null) {
      return new CallerIdentity(
          serviceId, safeUuid(delegated != null ? delegated : studentId), null, null);
    }
    MultiValueMap<String, String> caseInsensitive = new org.springframework.http.HttpHeaders();
    caseInsensitive.addAll(headers);
    String userId = delegated != null ? delegated : caseInsensitive.getFirst(IdentityHeaders.USER_ID);
    if (userId == null || userId.isBlank()) {
      userId = studentId;
    }
    String requestId = caseInsensitive.getFirst(IdentityHeaders.REQUEST_ID);
    String traceparent = caseInsensitive.getFirst(IdentityHeaders.TRACEPARENT);
    return new CallerIdentity(serviceId, safeUuid(userId), requestId, traceparent);
  }

  /** Convierte un id de texto en {@link UUID}: si no es un UUID válido, deriva
   * uno determinístico a partir de sus bytes en vez de fallar.
   * @param id id crudo, posiblemente no-UUID o vacío.
   * @return UUID parseado/derivado; aleatorio si {@code id} es nulo/vacío */
  private UUID safeUuid(String id) {
    if (id == null || id.isBlank()) {
      return UUID.randomUUID();
    }
    try {
      return UUID.fromString(id);
    } catch (IllegalArgumentException e) {
      return UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
  }
}
