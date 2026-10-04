package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.SocketTimeoutException;

/** Clasifica los fallos de la ingesta asíncrona (HU 4477, T4487) en
 * transitorios —reintentar— o permanentes —Dead-Letter Queue—. Es una regla de
 * negocio pura, sin framework, para poder probarla aislada. */
public final class RagErrorClassifier {
  /** Primer status de la familia 5xx (fallo del servidor remoto). */
  private static final int SERVER_ERROR = 500;

  /** Umbral de error de servidor aplicado por esta instancia. */
  private final int serverErrorStatus;

  /** Crea el clasificador con sus umbrales predeterminados. */
  public RagErrorClassifier() {
    this.serverErrorStatus = SERVER_ERROR;
  }

  /** @param failure fallo capturado al procesar un job de ingesta
   * @return {@code true} si conviene reintentar; {@code false} si va a DLQ */
  public boolean isTransient(Throwable failure) {
    Throwable cause = failure;
    while (cause != null) {
      Boolean decided = classify(cause);
      if (decided != null) {
        return decided;
      }
      cause = cause.getCause();
    }
    // Regla cerrada (US #4446): solo se reintenta lo que se sabe transitorio. Un
    // fallo no tipificado va a DLQ, porque reintentarlo tres veces no lo arregla y
    // multiplica la carga sobre el gateway. El motivo crudo queda en last_error.
    return false;
  }

  /** @param cause un eslabón de la cadena de causas
   * @return la decisión si el tipo ya la determina, o {@code null} para seguir
   *     bajando por la cadena hasta el proveedor que la causó */
  private Boolean classify(Throwable cause) {
    return switch (cause) {
      // Documento cifrado, tipo no permitido, firma inválida o transcripción
      // ausente: reintentar devuelve exactamente el mismo resultado.
      case TranscriptNotFoundException ignored -> Boolean.FALSE;
      case InvalidDocumentSourceException ignored -> Boolean.FALSE;
      case HtmlExtractionException html -> isTransientHttpStatus(html.httpStatus());
      case CourseContentException content -> isTransientHttpStatus(content.httpStatus());
      // El proveedor no respondió a tiempo: es saturación, no un fallo del material.
      case SocketTimeoutException ignored -> Boolean.TRUE;
      case EmbeddingTimeoutException ignored -> Boolean.TRUE;
      case ProviderException provider -> isTransientProviderCategory(provider.category());
      default -> null;
    };
  }

  /** Traduce la categoría del proveedor a la regla de la US: un timeout de red o la
   * saturación del AI Gateway se reintenta. El resto va a DLQ porque la ingesta no
   * rota candidatos ni credenciales, y reintentar tres veces un 401, un modelo
   * inexistente o un despliegue mal configurado no lo arregla.
   * @param category categoría de la falla de proveedor
   * @return {@code true} para timeout, fallo de transporte y saturación */
  private boolean isTransientProviderCategory(ProviderFailureCategory category) {
    return switch (category) {
      case TIMEOUT, TRANSPORT_FAILURE, PROVIDER_FAILURE, CAPACITY_LIMITED -> true;
      default -> false;
    };
  }

  /** @param httpStatus status HTTP observado, o {@code 0} si no hubo respuesta
   * @return {@code true} para 0 (red) o 5xx; {@code false} para 4xx */
  private boolean isTransientHttpStatus(int httpStatus) {
    return httpStatus == 0 || httpStatus >= serverErrorStatus;
  }
}
