package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRequestTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.PolicyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Modelo de la función PRACTICAL_GRADER por el AI Gateway ({@link
 * GatewayExecutor}: presupuesto diario, breaker, timeout y uso), sin
 * reintentos: un reenvío ciego podría cobrar dos veces. Lo que no salió espera o
 * se rechaza sin cobro ({@link InferenceProviderFailures}); un timeout queda
 * incierto. El breaker es propio de la
 * función: lo abren solo las fallas de evaluar prácticos.
 */
@Component
@PracticalInferenceEnabled
public class GatewayPracticalGraderModel implements InferenceModelPort {
  /** Qué modelo atiende cada función. */
  private final FunctionModelConfigRepository configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentRepository deployments;
  /** Puerto runtime del proveedor. */
  private final ModelInvocationPort adapter;
  /** Decorador común de toda llamada a un proveedor. */
  private final GatewayExecutor executor;
  /** Precio y estimación de tokens. */
  private final GatewayUsageLog usage;
  /** Cotas de la llamada. */
  private final PracticalInferenceLimits limits;
  /** Key personal que un docente activó para el evaluador de prácticos del curso. */
  private PersonalKeyAttempt personalKeys = PersonalKeyAttempt.NONE;
  /** Activations of the teacher key, to tell why the organization graded; {@code null} without them. */
  private PersonalKeyRouting routing;
  /** Qué key personal y modelo de la organización rigen. */
  private FunctionAvailabilityResolver availability = FunctionAvailabilityResolver.ORGANIZATION_ONLY;
  /** Qué hace la llamada con la política: cortar, respaldar, reservar. */
  private PolicyRouting policyRouting = PolicyRouting.NONE;

  /** @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param adapterParam puerto runtime del proveedor
   * @param executorParam decorador del AI Gateway
   * @param usageParam precio y estimación de tokens
   * @param limitsParam cotas de la llamada */
  public GatewayPracticalGraderModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam,
      GatewayUsageLog usageParam, PracticalInferenceLimits limitsParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.usage = usageParam;
    this.limits = limitsParam;
  }

  /** @param personalKeysParam activaciones de la key personal por curso */
  @Autowired(required = false)
  void setPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.routing = personalKeysParam;
    this.personalKeys = new PersonalKeyAttempt(personalKeysParam);
    this.availability = new FunctionAvailabilityResolver(personalKeysParam);
    this.policyRouting = new PolicyRouting(availability);
  }

  /** {@inheritDoc} */
  @Override
  public boolean available(UUID courseCohortId) {
    return deployment(courseCohortId).isPresent();
  }

  /** Con política guardada: la retiene si la política corta la función y sale
   * por la key del docente si es la que sirve; sin fila rige lo de siempre.
   * {@inheritDoc} */
  @Override
  public Route route(UUID courseCohortId) {
    return new PracticalGraderRoutes(availability, this::query).route(courseCohortId);
  }

  /** HALF_OPEN no frena: esta llamada prueba al proveedor y no queda trabado.
   * {@inheritDoc} */
  @Override
  public boolean ready(UUID courseCohortId) {
    return deployment(courseCohortId)
        .flatMap(deployment -> executor.breakerState(target(deployment).breakerKey()))
        .map(state -> state != CircuitBreaker.State.OPEN)
        .orElse(true);
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal estimateUsd(UUID courseCohortId, List<InferenceOperation.Message> messages,
      Integer maxOutputTokens) {
    var deployment = deployment(courseCohortId).orElse(null);
    if (deployment == null) {
      return BigDecimal.ZERO;
    }
    return usage.costOf(provider(deployment), deployment.modelId(), inputTokens(messages),
        limits.outputTokens(maxOutputTokens));
  }

  /** Every call of one inference (teacher key and organization fallback) carries
   * the same provider session id, which hosts like OpenCode Go require.
   * {@inheritDoc} */
  @Override
  public Reply invoke(InferenceKey key, InferenceOperation.Payload payload) {
    return ProviderSessionScope.withInference(key.inferenceId(), () -> invokeInSession(key, payload));
  }

  private Reply invokeInSession(InferenceKey key, InferenceOperation.Payload payload) {
    var attribution = new AiCallAttribution(AiCallDomain.PRACTICAL_GRADER, key.courseCohortId(), null);
    // Decisión del 2026-10-24: si un docente activó su key para el evaluador de
    // prácticos del curso, se prueba primero; ante una falla que no generó
    // sigue el modelo del curso, que es el que reservó el presupuesto. Un
    // timeout sí generó (o pudo generar): resultado incierto, nunca se repite
    // con la key de la plataforma.
    var decision = AiCallScope.with(attribution,
        () -> policyRouting.decide(query(key.courseCohortId())));
    var teacherFailure = new AtomicReference<RuntimeException>();
    var personal = AiCallScope.with(attribution,
        () -> personalReply(decision, key, new PersonalCall(payload, attribution, teacherFailure)));
    if (personal.isPresent()) {
      return personal.get();
    }
    policyRouting.requireFallback(decision);
    var deployment = deployment(key.courseCohortId())
        .orElseThrow(() -> new InferenceProviderRejectedException("no model assigned"));
    try {
      var graded = policyRouting.organization(decision, () -> call(deployment, null, payload, attribution),
          reply -> reply.costUsd() == null ? BigDecimal.ZERO : reply.costUsd());
      return withFallback(graded, fallbackReason(decision, teacherFailure.get(), attribution));
    } catch (ModelTimeoutException e) {
      throw new InferenceOutcomeUnknownException("provider timeout", e);
    } catch (RuntimeException e) {
      throw InferenceProviderFailures.classify(key, provider(deployment) + "/" + deployment.modelId(), e);
    }
  }

  // The call of the teacher key and where its failure is kept, to tell why the organization graded instead.
  private record PersonalCall(InferenceOperation.Payload payload, AiCallAttribution attribution,
      AtomicReference<RuntimeException> failure) { }

  private Optional<Reply> personalReply(FunctionAvailabilityResolver.Decision decision, InferenceKey key,
      PersonalCall personalCall) {
    try {
      return policyRouting.personal(decision, PersonalKeyUse.PRACTICAL_GRADER, personalKeys, candidate -> {
        try {
          return call(candidate.deployment(), candidate.credentialId(), personalCall.payload(),
              personalCall.attribution());
        } catch (ModelTimeoutException e) {
          throw new InferenceOutcomeUnknownException("provider timeout", e);
        } catch (RuntimeException e) {
          var classified = InferenceProviderFailures.classify(key,
              provider(candidate.deployment()) + "/" + candidate.deployment().modelId(), e);
          personalCall.failure().set(classified);
          throw classified;
        }
      });
    } catch (ModelTimeoutException e) {
      throw new InferenceOutcomeUnknownException("provider timeout", e);
    }
  }

  // Why the organization key graded: the teacher key was tried and failed (rejected by the provider, or could
  // not be served), or it was not tried because it is suspended, outside the admitted models, or missing.
  private ModelRun.FallbackReason fallbackReason(FunctionAvailabilityResolver.Decision decision,
      RuntimeException teacherFailure, AiCallAttribution attribution) {
    if (decision.primary() == FunctionAvailabilityResolver.Source.PERSONAL) {
      return teacherFailure instanceof InferenceProviderRejectedException
          || teacherFailure instanceof InferenceRequestTooLargeException
          ? ModelRun.FallbackReason.TEACHER_KEY_REJECTED : ModelRun.FallbackReason.TEACHER_KEY_UNAVAILABLE;
    }
    var check = routing == null ? null : routing.inspect(PersonalKeyUse.PRACTICAL_GRADER, attribution);
    if (check == null) {
      return ModelRun.FallbackReason.NO_TEACHER_KEY;
    }
    return switch (check.state()) {
      case SUSPENDED, NO_BALANCE -> ModelRun.FallbackReason.TEACHER_KEY_SUSPENDED;
      case NOT_ALLOWED -> ModelRun.FallbackReason.TEACHER_KEY_NOT_ALLOWED;
      case USABLE, STUDENT_CAP -> ModelRun.FallbackReason.TEACHER_KEY_UNAVAILABLE;
      case ABSENT -> ModelRun.FallbackReason.NO_TEACHER_KEY;
    };
  }

  private static Reply withFallback(Reply reply, ModelRun.FallbackReason reason) {
    var run = reply.run() == null ? null
        : reply.run().withCredential(ModelRun.Credential.organization(reason));
    return new Reply(reply.text(), reply.truncated(), reply.costUsd(), reply.providerReported(), run);
  }

  // Con la key de un docente (credentialId) el costo no es de la plataforma: la
  // reserva se libera entera.
  private Reply call(ModelDeploymentSummary deployment, UUID credentialId, InferenceOperation.Payload payload,
      AiCallAttribution attribution) {
    var timeout = limits.timeout(payload.timeoutMs());
    int outputCap = limits.outputTokens(payload.maxOutputTokens());
    var request = new ModelInvocationRequest(ModelFunction.PRACTICAL_GRADER, join(payload, "system"),
        join(payload, "user"), timeout, deployment.modelId(), false)
        .withConversation(new AssistantConversation(chat(payload), List.of()));
    var invocation = new ResolvedModelInvocation(request, deployment, null, null, outputCap,
        payload.outputSchema());
    int estimatedIn = inputTokens(payload.messages());
    guardRequestSize(deployment, credentialId, payload, estimatedIn, outputCap, attribution);
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.PRACTICAL_GRADER, provider(deployment), deployment.modelId(),
            credentialId),
        new GatewayExecutor.Execution<>(estimatedIn, timeout, new GatewayExecutor.Callbacks<>(
            () -> adapter.invoke(invocation),
            result -> new int[] {
              result.inputTokens() != null ? result.inputTokens() : estimatedIn,
              result.outputTokens() != null ? result.outputTokens() : GatewayUsageLog.estimateTokens(result.text())
            },
            result -> { })),
        new GatewayExecutor.FailurePolicy(
            "El evaluador de prácticos superó el timeout de " + timeout.toMillis() + "ms",
            "Fallo al invocar el evaluador de prácticos", ModelTimeoutException::new, false),
        attribution);
    ModelInvocationResult result = AiCallScope.with(attribution, () -> executor.run(spec));
    return reply(result, deployment, estimatedIn, outputCap, credentialId != null);
  }

  // Pre-call guard: a deployment with max_request_tokens rejects, without
  // calling the provider, a request whose estimated input plus requested output
  // exceeds it (the way Groq counts a request against its per-minute cap).
  // The limit is an explicit operator value, never a default; a deployment
  // without one has no local limit. Logged in ai_call_log with attempts=0.
  private void guardRequestSize(ModelDeploymentSummary deployment, UUID credentialId,
      InferenceOperation.Payload payload, int estimatedIn, int outputCap, AiCallAttribution attribution) {
    var limit = deployments.maxRequestTokens(deployment.id());
    if (limit.isEmpty() || (long) estimatedIn + outputCap <= limit.getAsInt()) {
      return;
    }
    long bytes = payload.messages().stream()
        .mapToLong(m -> m.content() == null ? 0 : m.content().getBytes(StandardCharsets.UTF_8).length).sum();
    usage.record(new GatewayUsageLog.CallOutcome(
        new GatewayUsageLog.CallIdentity(ModelFunction.PRACTICAL_GRADER, provider(deployment), deployment.modelId(),
            credentialId),
        new GatewayUsageLog.CallMetrics(0, GatewayUsageLog.Outcome.REQUEST_TOO_LARGE, estimatedIn, 0, 0)),
        attribution);
    throw new InferenceRequestTooLargeException(String.format(Locale.ROOT,
        "pre-call guard (REQUEST_TOO_LARGE): estimated_input_tokens=%d + max_output_tokens=%d > "
            + "max_request_tokens=%d of deployment %s; request_bytes=%d",
        estimatedIn, outputCap, limit.getAsInt(), deployment.id(), bytes), null);
  }

  private static GatewayExecutor.Target target(ModelDeploymentSummary deployment) {
    return new GatewayExecutor.Target(ModelFunction.PRACTICAL_GRADER, provider(deployment), deployment.modelId());
  }

  /** El proveedor no permite consultar una llamada por id: lo incierto queda
   * así, con la reserva tomada, hasta que el llamador regenere con otro id.
   * {@inheritDoc} */
  @Override
  public Optional<Reply> lookup(InferenceKey key) {
    return Optional.empty();
  }

  private Reply reply(ModelInvocationResult result, ModelDeploymentSummary deployment, int estimatedIn,
      int outputCap, boolean personalKey) {
    boolean reported = result.inputTokens() != null && result.outputTokens() != null;
    int in = result.inputTokens() != null ? result.inputTokens() : estimatedIn;
    int out = result.outputTokens() != null ? result.outputTokens() : GatewayUsageLog.estimateTokens(result.text());
    ModelRun.FinishReason finish = finishReason(result, outputCap);
    boolean truncated = finish == ModelRun.FinishReason.LENGTH;
    var run = new ModelRun(new ModelRun.Model(provider(deployment), deployment.modelId(), deployment.modelVersion()),
        new ModelRun.Usage(in, out, reported), finish,
        personalKey ? ModelRun.Credential.personal() : ModelRun.Credential.organization(null));
    var cost = personalKey ? BigDecimal.ZERO : usage.costOf(provider(deployment), deployment.modelId(), in, out);
    return new Reply(result.text(), truncated, cost, reported, run);
  }

  // El motivo que informa el proveedor manda; sin él, se infiere del tope.
  // outputTokens ya trae el razonamiento, que el proveedor cobra como salida.
  private static ModelRun.FinishReason finishReason(ModelInvocationResult result, int outputCap) {
    if (result.completion().finish() != null) {
      return result.completion().finish();
    }
    if (result.outputTokens() == null) {
      return null;
    }
    return result.outputTokens() >= outputCap ? ModelRun.FinishReason.LENGTH : ModelRun.FinishReason.STOP;
  }

  // Disponibilidad que ve el solicitante: solo la organización,
  // nunca la key personal (comportamiento de siempre).
  private Optional<ModelDeploymentSummary> deployment(UUID courseCohortId) {
    return availability.organization(query(courseCohortId)).organizationConfig()
        .flatMap(config -> deployments.byId(config.modelDeploymentId()));
  }

  private FunctionAvailabilityResolver.Query query(UUID courseCohortId) {
    return FunctionAvailabilityResolver.query(ModelFunction.PRACTICAL_GRADER, PersonalKeyUse.PRACTICAL_GRADER,
        () -> configs.find(ModelFunction.PRACTICAL_GRADER, courseCohortId)
            .map(FunctionModelConfigRepository.Config::toConfiguration));
  }

  private static int inputTokens(List<InferenceOperation.Message> messages) {
    return messages.stream().mapToInt(m -> GatewayUsageLog.estimateTokens(m.content())).sum();
  }

  // The messages keep their roles and order: system out of band, then the turns as
  // the caller wrote them.
  private static List<ChatMessage> chat(InferenceOperation.Payload payload) {
    return payload.messages().stream().map(message -> switch (message.role()) {
      case "system" -> ChatMessage.system(message.content());
      case "assistant" -> ChatMessage.assistant(message.content());
      default -> ChatMessage.user(message.content());
    }).toList();
  }

  private static String join(InferenceOperation.Payload payload, String role) {
    return payload.messages().stream().filter(m -> role.equals(m.role()))
        .map(InferenceOperation.Message::content).collect(Collectors.joining("\n\n"));
  }

  private static String provider(ModelDeploymentSummary deployment) {
    return deployment.provider() == null ? "" : deployment.provider().toLowerCase(Locale.ROOT);
  }
}
