package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;

/** Clasificación compartida por los despachos legacy y contextual. */
@SuppressWarnings("PMD.CommentSize")
final class GatewayCallFailure {
  private GatewayCallFailure() { }

  /** @param cause causa recibida del provider
   * @return si el fallo impide reintentar el mismo provider */
  static boolean isNonTransient(Throwable cause) {
    if (cause instanceof ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure) {
      return true;
    }
    if (cause instanceof ProviderException providerException) {
      String code = providerException.code();
      if (code == null) {
        return false;
      }
      if (code.startsWith("PROVIDER_HTTP_4")) {
        return true;
      }
      return switch (code) {
        case "INVALID_CREDENTIAL",
            "SECRET_STORE_UNAVAILABLE",
            "INVALID_CONFIGURATION",
            "INVALID_PROVIDER",
            "PROVIDER_NOT_INSTALLED",
            "PROVIDER_AUTHENTICATION_FAILED",
            "PROVIDER_INVALID_REQUEST",
            "PROVIDER_MODEL_NOT_FOUND" -> true;
        default -> false;
      };
    }
    return false;
  }

  /** HU 10088: con el Vault caído la llamada falla antes de llegar al proveedor;
   * se registra como "almacén de claves no disponible" para no buscar el
   * problema en el proveedor.
   * @param failure error de la llamada (se recorre su cadena de causas)
   * @return si la causa es que el almacén de claves no respondió */
  static GatewayUsageLog.Outcome failureOutcome(Throwable failure) {
    if (isSecretStoreUnavailable(failure)) {
      return GatewayUsageLog.Outcome.SECRET_STORE_UNAVAILABLE;
    }
    if (isClientCancel(failure)) {
      return GatewayUsageLog.Outcome.CANCELLED;
    }
    return isRequestTooLarge(failure) ? GatewayUsageLog.Outcome.REQUEST_TOO_LARGE
        : GatewayUsageLog.Outcome.PROVIDER_ERROR;
  }

  /** @param failure error of the call (its cause chain is walked)
   * @return whether the caller cancelled a streamed call, which is not a provider failure */
  static boolean isClientCancel(Throwable failure) {
    var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure error of the call (its cause chain is walked)
   * @return whether the provider rejected the request for its size */
  static boolean isRequestTooLarge(Throwable failure) {
    var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider
          && provider.category() == ProviderFailureCategory.REQUEST_TOO_LARGE) {
        return true;
      }
    }
    return false;
  }

  /** @param failure error de la llamada (se recorre su cadena de causas)
   * @return si la causa es que el almacén de claves no respondió */
  static boolean isSecretStoreUnavailable(Throwable failure) {
    var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider && "SECRET_STORE_UNAVAILABLE".equals(provider.code())) {
        return true;
      }
    }
    return false;
  }
}
