package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Callbacks;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Execution;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.FailurePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Target;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassifierInput;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationQuotaExhaustedException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier.Metered;
import java.time.Duration;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import java.util.Optional;

/** Corre un clasificador de moderación dentro del AI Gateway (MOD-H08): el
 * gateway pone presupuesto, breaker, timeout y registro de uso; el adapter
 * habla con el proveedor y parsea el veredicto dentro de la llamada, así una
 * respuesta rota es un fallo transitorio. Toda falla sale como excepción y el
 * Round Robin prueba al siguiente. Sin reintentos propios. */
public final class GatewayModerationClassifier implements ModerationClassifierPort {

  /** Reintento propio del gateway: lo decide el Round Robin, no el gateway. */
  private static final boolean NO_RETRY = false;

  /** Clasificador real. */
  private final ModerationClassifierPort delegate;
  /** Punto único de paso a los proveedores de IA. */
  private final GatewayExecutor executor;
  /** Función del gateway: en vivo o en lote. */
  private final ModelFunction function;
  /** Tiempo máximo de cada llamada al proveedor. */
  private final Duration timeout;

  /** @param delegateParam clasificador real
   * @param executorParam gateway
   * @param functionParam función del gateway (en vivo o lote)
   * @param timeoutParam tiempo máximo de la llamada */
  public GatewayModerationClassifier(
      ModerationClassifierPort delegateParam,
      GatewayExecutor executorParam,
      ModelFunction functionParam,
      Duration timeoutParam) {
    this.delegate = delegateParam;
    this.executor = executorParam;
    this.function = functionParam;
    this.timeout = timeoutParam;
  }

  /** La atribución (dominio, curso y usuario) se lee del hilo llamador, que es
   * donde vale el {@link AiCallScope}. No pensado para extensión.
   * @param request candidato y contexto
   * @return veredicto del proveedor en formato común
   * @throws RuntimeException si el gateway corta (presupuesto, breaker,
   *     timeout) o el proveedor falla: el Round Robin cae al siguiente */
  @Override
  public ClassificationResult classify(ClassificationRequest request) {
    int estimatedInput = GatewayUsageLog.estimateTokens(ClassifierInput.render(request));
    Spec<Metered> spec =
        new Spec<>(
            new Target(function, providerKey(), model(), credentialId(), null),
            new Execution<>(
                estimatedInput,
                timeout,
                new Callbacks<>(() -> meter(request), GatewayModerationClassifier::usageOf, m -> { })),
            failurePolicy(),
            attribution());
    try {
      return ProviderCostScope.with(null, () -> executor.run(spec).result());
    } catch (BudgetExceededException noBudget) {
      // Sin cuota no es un corte pasajero: IA fuera de servicio.
      throw new ModerationQuotaExhaustedException(noBudget);
    }
  }

  // Todo lo que clasifica es moderación: sin alcance (lotes del
  // corpus) no queda sin atribuir.
  private static AiCallAttribution attribution() {
    AiCallAttribution current = AiCallScope.current();
    return new AiCallAttribution(AiCallDomain.MODERATION, current.courseCohortId(), current.userId());
  }

  /** No pensado para extensión.
   * @return id del proveedor envuelto (no la clave del gateway) */
  @Override
  public String providerId() {
    return delegate.providerId();
  }

  /** No pensado para extensión.
   * @return la configuración del adapter envuelto */
  @Override
  public Optional<ProviderConfig> config() {
    return delegate.config();
  }

  private Metered meter(ClassificationRequest request) {
    if (delegate instanceof MeteredClassifier metered) {
      return metered.classifyMetered(request);
    }
    return new Metered(delegate.classify(request), null);
  }

  private java.util.UUID credentialId() {
    return delegate instanceof AssignedClassifier assigned ? assigned.target().credential().id() : null;
  }

  private String providerKey() {
    return ModerationGatewayProviders.keyOf(delegate.providerId(), function);
  }

  private String model() {
    return delegate.config().map(ProviderConfig::model).orElse(delegate.providerId());
  }

  private FailurePolicy failurePolicy() {
    String provider = delegate.providerId();
    return new FailurePolicy(
        "El proveedor de moderación '" + provider + "' superó el tiempo",
        "El proveedor de moderación '" + provider + "' falló",
        ModelTimeoutException::new,
        NO_RETRY);
  }

  /** @param metered veredicto y uso informado
   * @return tokens de entrada y salida, o {@code null} si el proveedor no los
   *     informa (el gateway usa la estimación de la entrada) */
  private static int[] usageOf(Metered metered) {
    return metered.usage() == null
        ? null
        : new int[] {metered.usage().inputTokens(), metered.usage().outputTokens()};
  }
}
