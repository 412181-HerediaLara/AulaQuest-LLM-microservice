package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Function;
import javax.net.ssl.SSLException;

/** Recorre causas sin inspeccionar mensajes.
 * Los tipos SDK se resuelven en cada adapter. */
public final class ProviderFailureNormalizer {
  private ProviderFailureNormalizer() { }

  /** Conserva el código legacy y la causa, agregando solamente señales comprobadas.
   * @param message mensaje controlado del adapter, nunca tomado del SDK
   * @param cause causa original de inferencia
   * @param sdkSignal traductor de tipos SDK definido en el adapter
   * @return excepción SPI compatible con consumidores existentes */
  public static ProviderException normalize(
      String message, Throwable cause, Function<Throwable, ProviderFailure> sdkSignal) {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", message, cause, classify(cause, sdkSignal),
        ProviderException.diagnosticOf(cause));
  }

  private static ProviderFailure classify(Throwable cause, Function<Throwable, ProviderFailure> sdkSignal) {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    ProviderFailure found = ProviderFailure.UNKNOWN;
    for (Throwable current = cause; current != null && visited.add(current); current = current.getCause()) {
      ProviderFailure signal = sdkSignal.apply(current);
      if (signal.httpStatus() != null) {
        return signal;
      }
      if (signal.category() == ProviderFailureCategory.UNKNOWN) {
        signal = transportSignal(current);
      }
      if (found.category() == ProviderFailureCategory.UNKNOWN) {
        found = signal;
      }
    }
    return found;
  }

  private static ProviderFailure transportSignal(Throwable cause) {
    return switch (cause) {
      case HttpTimeoutException timeout -> ProviderFailure.of(ProviderFailureCategory.TIMEOUT);
      case SocketTimeoutException timeout -> ProviderFailure.of(ProviderFailureCategory.TIMEOUT);
      case ConnectException connection -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      case NoRouteToHostException routing -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      case UnknownHostException host -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      case SocketException socket -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      case SSLException tls -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      case UnresolvedAddressException address -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      default -> ProviderFailure.UNKNOWN;
    };
  }
}
