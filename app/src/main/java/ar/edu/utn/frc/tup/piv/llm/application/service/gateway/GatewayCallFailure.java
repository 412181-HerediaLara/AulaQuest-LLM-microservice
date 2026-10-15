package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;

/** Clasificación compartida por los despachos legacy y contextual. */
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
}
