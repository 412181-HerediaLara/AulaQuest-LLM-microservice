package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionAdmissionPolicy;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpHeaders;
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
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.agent.mention";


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

  /** Habilitación del agente y IA del curso: la misma política que usa el
   * consumidor de eventos (#4050). */
  private final MentionAdmissionPolicy admissionPolicy;
  /** Identidad financiera y replay, separados del anti-bucle. */
  private final AgentFinancialAdmission finance;

  /** @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param admission identidad del Gateway, habilitación y métricas
   * @param courseAiGuardParam guarda de disponibilidad de IA por cohorte */
  @Autowired
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      MentionAdmission admission,
      CourseAiGuard courseAiGuardParam) {
    this.service = serviceParam;
    this.senderValidator = senderValidatorParam;
    this.circuitBreaker = circuitBreakerParam;
    this.sanitizer = sanitizerParam;
    MentionAdmission safeAdmission =
        admission != null ? admission : MentionAdmission.none();
    this.gatewayAuthorization = safeAdmission.gatewayAuthorization();
    this.finance = new AgentFinancialAdmission(serviceParam, safeAdmission.gatewayAuthorization());
    this.metrics = safeAdmission.metrics();
    this.admissionPolicy = new MentionAdmissionPolicy(safeAdmission.enablement(), courseAiGuardParam);
  }

  /** @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes
   * @param admission identidad del Gateway, habilitación y métricas */
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam,
      MentionAdmission admission) {
    this(
        serviceParam,
        senderValidatorParam,
        circuitBreakerParam,
        sanitizerParam,
        admission,
        null);
  }

  /** Construye el controlador sin controles de admisión.
   * @param serviceParam servicio que resuelve la mención (RAG + citas)
   * @param senderValidatorParam valida que el rol del remitente pueda
   * @param circuitBreakerParam corta el hilo si detecta un posible bucle
   * @param sanitizerParam limpia auto-menciones del texto antes */
  public AgentMentionController(
      AgentMentionService serviceParam,
      MentionSenderValidator senderValidatorParam,
      MentionLoopCircuitBreaker circuitBreakerParam,
      AgentSelfMentionSanitizer sanitizerParam) {
    this(
        serviceParam,
        senderValidatorParam,
        circuitBreakerParam,
        sanitizerParam,
        MentionAdmission.none());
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
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping({"/api/llm/v1/agent/mentions", "${app.api.private-path:/api/llm}/v1/agent/mentions"})
  public ResponseEntity<?> handleMention(
      @Valid @RequestBody AgentMentionRequest request,
      @RequestHeader(required = false) MultiValueMap<String, String> headers) {

    metrics.recordReceived(request.cohortId());

    // 1. Validación de rol de remitente (LLM-S18-H02 CA2/CA5)
    if (!senderValidator.isAuthorized(request.senderRole())) {
      return discard(AgentMentionMetrics.Outcome.DROPPED_ROLE, request);
    }

    // 1b. El rol declarado debe coincidir con el usuario real del Gateway
    // (#4060)
    if (gatewayAuthorization != null
        && gatewayAuthorization.check(request.senderRole())
            == AgentGatewayAuthorization.Decision.DROP) {
      return discard(AgentMentionMetrics.Outcome.DROPPED_ROLE, request);
    }

    // 1c. Curso sin IA o sin el agente habilitado: se descarta sin RAG ni
    // modelo
    //     (FR-011, AC-6, #4050). La regla es la misma que en el camino por
    // eventos.
    var courseDecision = admissionPolicy.courseDecision(request.cohortUuid());
    if (courseDecision == MentionAdmissionPolicy.Decision.AI_DISABLED) {
      return discard(AgentMentionMetrics.Outcome.AI_DISABLED, request);
    }
    if (courseDecision == MentionAdmissionPolicy.Decision.COURSE_DISABLED) {
      return discard(AgentMentionMetrics.Outcome.COURSE_DISABLED, request);
    }

    // 1d. Reintento de una mención ya resuelta: se repite antes del anti-bucle
    //     para que no consuma la ventana del hilo (#6686)
    var functionalRequest = toServiceRequest(request);
    CallerIdentity financialActor = finance.actor(functionalRequest);
    var stored = finance.stored(functionalRequest, financialActor);
    if (stored.isPresent()) {
      return ResponseEntity.ok(toResponse(stored.get()));
    }

    // 2. Control de bucle por hilo (LLM-S18-H02 CA4)
    var loopResult = circuitBreaker.evaluateMention(request.threadId());
    if (!loopResult.allowed()) {
      recordLoop(loopResult, request, headers);
      Map<String, Object> loopParams = request.threadId() == null
          ? Map.of()
          : Map.of("threadId", request.threadId());
      ProblemDetail p =
          ProblemDetailsFactory.build(
              HttpStatus.TOO_MANY_REQUESTS,
              "Posible bucle detectado en el hilo",
              MentionLoopCircuitBreaker.CODE_LOOP_SUSPECTED,
              null);
      ProblemDetailsFactory.decorate(
          p, MentionLoopCircuitBreaker.CODE_LOOP_SUSPECTED, loopParams);
      p.setProperty("thread_id", request.threadId());
      return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(p);
    }

    if (service == null) {
      String clean = sanitizer.sanitizeText(request.text());
      return ResponseEntity.ok(new AgentMentionResponse(clean, Collections.emptyList(), "OK"));
    }

    CallerIdentity actor = financialActor == null ? extractActor(headers, request.studentId()) : financialActor;
    Optional<AgentMentionService.Response> serviceResponse =
        service.processMention(functionalRequest, actor);

    return serviceResponse
        .<ResponseEntity<?>>map(res -> ResponseEntity.ok(toResponse(res)))
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  private static AgentMentionResponse toResponse(AgentMentionService.Response res) {
    List<MentionCitationDto> citations =
        res.citations().stream()
            .map(c -> new MentionCitationDto(
                c.documentId(), c.documentName(), c.pageNumber(), c.chunkIndex(), c.excerpt()))
            .toList();
    return new AgentMentionResponse(res.replyText(), citations, res.status());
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

  /** Descarta la mención con 204 y la cuenta (#4051). Rol inválido y curso
   * sin agente no se registran en la tabla: ya quedan en la métrica (#6684).
   * @param outcome motivo del descarte
   * @param request mención descartada
   * @return 204 sin cuerpo */
  private ResponseEntity<?> discard(
      AgentMentionMetrics.Outcome outcome, AgentMentionRequest request) {
    metrics.recordOutcome(outcome, request.cohortId());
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
    MultiValueMap<String, String> caseInsensitive = new HttpHeaders();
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
      return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }
  }
}
