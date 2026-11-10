package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;

/** Hechos seguros, sin causa técnica ni datos del request.
 * @param signal señal propia del Gateway o del provider
 * @param failure metadata del SPI, UNKNOWN si no está disponible */
public record GatewayFailureSignal(Signal signal, ProviderFailure failure) {
  /** @param signal señal obligatoria
   * @param failure metadata obligatoria, aunque sea UNKNOWN */
  public GatewayFailureSignal {
    Objects.requireNonNull(signal, "signal");
    Objects.requireNonNull(failure, "failure");
  }

  /** Examina tipos y causas; no inspecciona mensajes ni códigos legacy.
   * @param cause causa técnica interna
   * @return señal segura para política y diagnóstico */
  public static GatewayFailureSignal from(Throwable cause) {
    var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
    ProviderFailure provider = null;
    Throwable current = cause;
    while (current != null && visited.add(current)) {
      Signal gateway = gatewaySignal(current);
      if (gateway != null) {
        return gateway(gateway);
      }
      if (provider == null && current instanceof ProviderException exception) {
        provider = exception.metadata();
      }
      current = current.getCause();
    }
    return new GatewayFailureSignal(Signal.PROVIDER, provider == null ? ProviderFailure.UNKNOWN : provider);
  }

  /** @param signal señal del Gateway comprobada por su componente dueño
   * @return hechos sin metadata de provider inventada */
  public static GatewayFailureSignal gateway(Signal signal) {
    return new GatewayFailureSignal(signal, ProviderFailure.UNKNOWN);
  }

  private static Signal gatewaySignal(Throwable cause) {
    return switch (cause) {
      case SecretStoreUnavailableException ignored ->
          Signal.SECRET_STORE_UNAVAILABLE;
      case EconomicFailure ignored -> Signal.GUARDRAIL;
      case InterruptedException ignored -> Signal.CANCELLED;
      case CancellationException ignored -> Signal.CANCELLED;
      case BudgetExceededException ignored -> Signal.BUDGET_EXHAUSTED;
      case InvalidModelResponseException ignored -> Signal.INVALID_RESPONSE;
      case ProviderUnavailableException ignored -> Signal.BREAKER_REJECTED;
      case ModelTimeoutException ignored -> Signal.ATTEMPT_TIMEOUT;
      case TimeoutException ignored -> Signal.ATTEMPT_TIMEOUT;
      case InvocationDeadlineExceededException ignored -> Signal.DEADLINE_EXHAUSTED;
      case StreamCancelledException ignored -> Signal.CANCELLED;
      default -> null;
    };
  }
}
