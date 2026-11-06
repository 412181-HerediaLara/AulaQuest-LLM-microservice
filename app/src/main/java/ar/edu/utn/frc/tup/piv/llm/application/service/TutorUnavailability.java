package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.Locale;

/** Por qué el tutor no respondió, dicho de dos formas: el detalle para el log
 * (qué le pasó a cada modelo) y un aviso para el alumno según la causa, sin
 * nombres de modelo, proveedor ni datos internos. */
final class TutorUnavailability {

  /** Causa que ve el alumno. */
  enum Cause {
    /** El modelo no respondió dentro del plazo. */
    TIMEOUT,
    /** Se agotó el cupo, el presupuesto o el proveedor limitó el uso. */
    CAPACITY,
    /** Cualquier otra falla del proveedor o de la configuración. */
    PROVIDER
  }

  private TutorUnavailability() { }

  /** @param failure lo que impidió responder
   * @return la causa que se le informa al alumno */
  static Cause causeOf(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof ModelTimeoutException) {
        return Cause.TIMEOUT;
      }
      if (current instanceof BudgetExceededException || current instanceof EconomicFailure
          || current instanceof ProviderException provider
              && provider.category() == ProviderFailureCategory.CAPACITY_LIMITED) {
        return Cause.CAPACITY;
      }
    }
    return Cause.PROVIDER;
  }

  /** @param cause causa de la falla
   * @param language idioma de la respuesta ("es", "en" o "pt"); otro valor, español
   * @return el aviso para el alumno */
  static String studentMessage(Cause cause, String language) {
    String code = language == null ? "" : language.toLowerCase(Locale.ROOT);
    return switch (code) {
      case "en" -> english(cause);
      case "pt" -> portuguese(cause);
      default -> spanish(cause);
    };
  }

  private static String spanish(Cause cause) {
    return switch (cause) {
      case TIMEOUT -> "El tutor tardó demasiado en responder. Probá de nuevo en unos segundos.";
      case CAPACITY -> "Se agotó el cupo del tutor por ahora. Podés seguir con el desafío y volver a"
          + " preguntar más tarde.";
      case PROVIDER -> "El tutor tuvo un problema para responder. Probá de nuevo en unos segundos;"
          + " mientras, podés seguir con el desafío.";
    };
  }

  private static String english(Cause cause) {
    return switch (cause) {
      case TIMEOUT -> "The tutor took too long to answer. Try again in a few seconds.";
      case CAPACITY -> "The tutor has reached its usage limit for now. You can keep working on the"
          + " challenge and ask again later.";
      case PROVIDER -> "The tutor had a problem answering. Try again in a few seconds; meanwhile,"
          + " you can keep working on the challenge.";
    };
  }

  private static String portuguese(Cause cause) {
    return switch (cause) {
      case TIMEOUT -> "O tutor demorou demais para responder. Tente de novo em alguns segundos.";
      case CAPACITY -> "O limite de uso do tutor acabou por enquanto. Você pode continuar o desafio e"
          + " perguntar de novo mais tarde.";
      case PROVIDER -> "O tutor teve um problema para responder. Tente de novo em alguns segundos;"
          + " enquanto isso, você pode continuar o desafio.";
    };
  }

  /** @param signal señal del Gateway para el candidato
   * @param category categoría informada por el proveedor, o {@code null}
   * @return qué le pasó al candidato, en palabras, para el log */
  static String describe(Signal signal, ProviderFailureCategory category) {
    return switch (signal) {
      case ATTEMPT_TIMEOUT -> "el modelo no respondió dentro de su tiempo";
      case DEADLINE_EXHAUSTED -> "se terminó el plazo del turno";
      case BREAKER_REJECTED -> "salteado: breaker abierto por fallas recientes de ese proveedor";
      case BUDGET_EXHAUSTED -> "sin presupuesto para la función";
      case INVALID_RESPONSE -> "el modelo devolvió una respuesta inválida";
      case ATTEMPT_LIMIT_EXHAUSTED -> "se agotaron los intentos del turno";
      case FUNCTION_UNAVAILABLE -> "la función no tiene un modelo utilizable";
      case SECRET_STORE_UNAVAILABLE -> "no se pudo leer la key";
      case CANCELLED -> "pedido cancelado";
      case GUARDRAIL -> "cortado por un guardarraíl";
      case PROVIDER -> describe(category);
    };
  }

  private static String describe(ProviderFailureCategory category) {
    if (category == null) {
      return "falla del proveedor sin detalle";
    }
    return switch (category) {
      case CAPACITY_LIMITED -> "el proveedor limitó el uso (cupo o rate limit)";
      case TIMEOUT -> "el proveedor no respondió a tiempo";
      case ACCESS_DENIED -> "el proveedor rechazó la key";
      case TRANSPORT_FAILURE -> "falla de red con el proveedor";
      case RESOURCE_NOT_FOUND -> "el proveedor no encontró el recurso pedido";
      case INVALID_REQUEST -> "el proveedor rechazó el pedido";
      case REQUEST_TOO_LARGE -> "el pedido supera el tamaño que admite el modelo";
      case INVALID_CONFIGURATION -> "configuración inválida del modelo";
      case PROVIDER_FAILURE -> "error interno del proveedor";
      case UNKNOWN -> "falla del proveedor sin detalle";
    };
  }
}
