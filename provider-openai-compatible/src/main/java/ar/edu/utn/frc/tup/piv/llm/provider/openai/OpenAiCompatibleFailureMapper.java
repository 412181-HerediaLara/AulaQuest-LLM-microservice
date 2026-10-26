package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.exception.UnresolvedModelServerException;

/** Traduce excepciones del transporte y del SDK a fallos seguros del proveedor. */
final class OpenAiCompatibleFailureMapper {
  private OpenAiCompatibleFailureMapper() { }

  /** Normaliza una excepción sin exponer detalles internos del proveedor al llamador.
   * @param exception excepción del transporte, parser o SDK
   * @return excepción de proveedor con mensaje y categoría normalizados */
  static ProviderException normalize(Exception exception) {
    return ProviderFailureNormalizer.normalize(
        "El proveedor OpenAI compatible no pudo responder", exception,
        OpenAiCompatibleFailureMapper::sdkSignal);
  }

  private static ProviderFailure sdkSignal(Throwable cause) {
    return switch (cause) {
      case ProviderException provider -> provider.metadata();
      case HttpException http -> ProviderFailure.http(http.statusCode());
      case AuthenticationException access -> ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED);
      case ModelNotFoundException missing -> ProviderFailure.of(ProviderFailureCategory.RESOURCE_NOT_FOUND);
      case InvalidRequestException request -> ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST);
      case RateLimitException capacity -> ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED);
      case TimeoutException timeout -> ProviderFailure.of(ProviderFailureCategory.TIMEOUT);
      case InternalServerException processing -> ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE);
      case UnresolvedModelServerException address -> ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      default -> ProviderFailure.UNKNOWN;
    };
  }
}
