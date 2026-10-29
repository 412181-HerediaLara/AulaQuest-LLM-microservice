package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.SocketTimeoutException;

/** Clasifica los fallos de la ingesta asíncrona (HU 4477, T4487) en
 * transitorios —reintentar— o permanentes —Dead-Letter Queue—. Es una regla de
 * negocio pura, sin framework, para poder probarla aislada. Los fallos de
 * persistencia no se deciden acá: Spring traduce los errores de JDBC a sus
 * excepciones y el dominio no puede importarlas (AGENTS.md §4.B). Los
 * resuelve {@code RagIngestionJobWorker}. */
public final class RagErrorClassifier {
  /** Primer status de la familia 5xx (fallo del servidor remoto). */
  private static final int SERVER_ERROR = 500;

  /** Objeto inexistente en el almacenamiento (404 / NoSuchKey). */
  private static final int NOT_FOUND = 404;

  /** Rate limit del proveedor: se recupera esperando. */
  private static final int TOO_MANY_REQUESTS = 429;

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
    // Regla cerrada (US #4446): solo se reintenta lo que se sabe transitorio.
    // Un
    // fallo no tipificado va a DLQ, porque reintentarlo tres veces no lo
    // arregla y
    // multiplica la carga sobre el gateway. El motivo crudo queda en
    // last_error.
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
      // El proveedor de captions limitó o bloqueó la petición (cuerpo vacío,
      // 429): es saturación, no un fallo del material, así que se reintenta.
      case TranscriptBlockedException ignored -> Boolean.TRUE;
      case InvalidDocumentSourceException ignored -> Boolean.FALSE;
      case MaterialRejectionException ignored -> Boolean.FALSE;
      case RepositoryExtractionException repository ->
          repository.httpStatus() == 0
              || repository.httpStatus() == TOO_MANY_REQUESTS
              || repository.httpStatus() >= SERVER_ERROR;
      case HtmlExtractionException html -> isTransientHttpStatus(html.httpStatus());
      case CourseContentException content -> isTransientHttpStatus(content.httpStatus());
      // Un 404 del almacenamiento puede ser una réplica que todavía no tiene el
      // objeto recién subido: se reintenta con el backoff (#7607). Una URL
      // vencida o con firma inválida (400/403) no se arregla reintentando.
      case ObjectDownloadException download ->
          download.httpStatus() == NOT_FOUND || isTransientHttpStatus(download.httpStatus());
      // El proveedor no respondió a tiempo: es saturación, no un fallo del
      // material.
      case SocketTimeoutException ignored -> Boolean.TRUE;
      case EmbeddingTimeoutException ignored -> Boolean.TRUE;
      // Configuración inválida del modelo de embeddings o vector de dimensión
      // incorrecta: reintentar devuelve lo mismo hasta corregir la
      // configuración.
      case EmbeddingConfigurationException ignored -> Boolean.FALSE;
      case InvalidEmbeddingException ignored -> Boolean.FALSE;
      case OcrTimeoutException ignored -> Boolean.TRUE;
      // El AI Gateway (M1) ya distinguió caída del proveedor y timeout de
      // modelo.
      // ProviderException es final y estas dos no la extienden, así que sin
      // este
      // caso caían al default y mandaban el trabajo a DLQ en el primer intento.
      case ProviderUnavailableException ignored -> Boolean.TRUE;
      case ModelTimeoutException ignored -> Boolean.TRUE;
      // Presupuesto diario (GatewayBudget): no se recupera en los minutos que
      // dura
      // el backoff, así que reintentar solo consume los cuatro intentos y
      // termina
      // en el mismo DLQ con un motivo engañoso de "agotamiento de reintentos".
      case BudgetExceededException ignored -> Boolean.FALSE;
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
