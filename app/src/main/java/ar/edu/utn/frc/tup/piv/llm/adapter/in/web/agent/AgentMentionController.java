package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentLoopMetrics;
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

  /** Cuenta los bucles detectados y las menciones rechazadas, por curso. */
  private final AgentLoopMetrics loopMetrics;

  /** @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param gatewayAuthorizationParam contrasta el rol con la identidad del
   *     Gateway (#4060)
   * @param loopMetricsParam métricas del disyuntor por curso (#4058) */
  @Autowired
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      AgentGatewayAuthorization gatewayAuthorizationParam,
      AgentLoopMetrics loopMetricsParam) {
    this.service = serviceParam;
    this.senderValidator = senderValidatorParam;
    this.circuitBreaker = circuitBreakerParam;
    this.sanitizer = sanitizerParam;
    this.gatewayAuthorization = gatewayAuthorizationParam;
    this.loopMetrics = loopMetricsParam != null ? loopMetricsParam : new AgentLoopMetrics();
  }

  /** Construye el controlador sin métricas.
   * @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param gatewayAuthorizationParam contrasta el rol con la identidad del
   *     Gateway, o {@code null} para no contrastarlo */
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

    // 1. Validación de rol de remitente (LLM-S18-H02 CA2/CA5)
    if (!senderValidator.isAuthorized(request.senderRole())) {
      return ResponseEntity.noContent().build();
    }

    // 1b. El rol declarado debe coincidir con el usuario real del Gateway (#4060)
    if (gatewayAuthorization != null
        && gatewayAuthorization.check(request.senderRole())
            == AgentGatewayAuthorization.Decision.DROP) {
      return ResponseEntity.noContent().build();
    }

    // 2. Control de bucle por hilo (LLM-S18-H02 CA4)
    var loopResult = circuitBreaker.evaluateMention(request.threadId());
    if (!loopResult.allowed()) {
      recordLoop(loopResult, request.cohortId());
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
    AgentMentionService.Request serviceRequest =
        new AgentMentionService.Request(
            request.messageId(),
            request.cohortId(),
            request.threadId(),
            request.senderRole(),
            request.studentId(),
            request.text());

    Optional<AgentMentionService.Response> serviceResponse =
        service != null ? service.processMention(serviceRequest, actor) : Optional.empty();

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

  /** Sobrecarga para compatibilidad con la suite de pruebas LLM-S18-H02
   * el DTO legacy {@code agent.dto.AgentMentionRequest} en vez del DTO actual
   * del paquete {@code agent}.
   * @param req mención en formato DTO legacy.
   * @return 200 con la respuesta traducida al DTO legacy, o 204/429 según */
  public ResponseEntity<?> handleMention(
      ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.dto.AgentMentionRequest req) {
    if (req == null) {
      return ResponseEntity.noContent().build();
    }
    if (!senderValidator.isAuthorized(req.senderRole())) {
      return ResponseEntity.noContent().build();
    }
    var loopResult = circuitBreaker.evaluateMention(req.threadId());
    if (!loopResult.allowed()) {
      recordLoop(loopResult, req.cohortId());
      ProblemDetail p = ProblemDetail.forStatus(HttpStatus.TOO_MANY_REQUESTS);
      p.setDetail("Posible bucle detectado en el hilo");
      p.setProperty("code", MentionLoopCircuitBreaker.CODE_LOOP_SUSPECTED);
      p.setProperty("thread_id", req.threadId());
      return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(p);
    }
    if (service == null) {
      String clean = sanitizer.sanitizeText(req.text());
      return ResponseEntity.ok(
          new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.dto.AgentMentionResponse(
              req.messageId(), clean, false, Collections.emptyMap()));
    }
    AgentMentionRequest request =
        new AgentMentionRequest(
            req.messageId(),
            req.cohortId(),
            req.threadId(),
            req.senderRole(),
            req.studentId(),
            req.text());
    return handleMention(request, null);
  }

  private void recordLoop(MentionLoopCircuitBreaker.EvaluationResult loopResult, String cohortId) {
    if (loopResult.loopSuspected()) {
      loopMetrics.recordLoopSuspected(cohortId);
    } else {
      loopMetrics.recordLoopRejected(cohortId);
    }
  }

  /** Arma la identidad del llamador. El servicio y el usuario real salen de la
   * identidad del Gateway ({@code X-Service-Id}, {@code X-Delegated-User});
   * sin ella (tests sin {@code GatewayIdentityFilter}) se usa
   * {@code X-User-Id} y, por último, {@code studentId}.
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
