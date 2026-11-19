package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Respuesta del cuaderno con la key del alumno: nunca cae a la key del
 * docente ni a la del sistema. Solo lo que es de la credencial (rechazada,
 * limitada o sin saldo) avisa con 424; una caída del proveedor, un plazo
 * vencido o un modelo del curso retirado siguen como cualquier falla. */
final class StudentKeyReplies {
  /** Motivo cuando el proveedor rechazó la key (401/403 o revocada). */
  static final String INVALID_KEY = "invalid_key";
  /** Motivo cuando el proveedor limitó la key (429). */
  static final String RATE_LIMITED = "rate_limited";
  /** Motivo cuando la cuenta de la key se quedó sin saldo. */
  static final String QUOTA_EXHAUSTED = "quota_exhausted";

  private StudentKeyReplies() { }

  /** @param models AI Gateway
   * @param prompt instrucciones, pedido y plazo
   * @param key key del alumno y modelo del curso
   * @return la respuesta del modelo */
  static ModelInvocationResult invoke(ModelInvocationService models, Prompt prompt, StudentKeyUse key) {
    try {
      return models.invokeAgentWithStudentKey(ModelFunction.AGENT,
          new ModelInvocationService.AgentPrompt(prompt.system(), prompt.user(), prompt.timeout()), key.call());
    } catch (RuntimeException failure) {
      // Un CodedException (gate, política) no tiene causa del proveedor: sigue igual.
      throw reasonOf(failure).map(reason -> failed(key, reason, failure)).orElseThrow(() -> failure);
    }
  }

  /** Genera con la key del alumno si responde con ella; si no, con la del curso.
   * @param models AI Gateway
   * @param prompt instrucciones, pedido y plazo
   * @param student alumno autenticado
   * @param key key del alumno, o {@code null} para la del curso
   * @return el texto del modelo, vacío si no devolvió nada */
  static String generate(ModelInvocationService models, Prompt prompt, CallerIdentity student, StudentKeyUse key) {
    var result = key != null ? invoke(models, prompt, key)
        : models.invokeWithActor(ModelFunction.AGENT, prompt.system(), prompt.user(), prompt.timeout(), student);
    return result != null && result.text() != null ? result.text() : "";
  }

  // Recorre la causa: el gateway devuelve el ProviderException tal cual cuando
  // no se reintenta (401/403) y envuelto cuando agotó los reintentos.
  static Optional<String> reasonOf(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ProviderException provider) {
        return reasonOf(provider);
      }
    }
    return Optional.empty();
  }

  private static Optional<String> reasonOf(ProviderException provider) {
    return switch (provider.category()) {
      case ACCESS_DENIED -> Optional.of(INVALID_KEY);
      case CAPACITY_LIMITED -> Optional.of(provider.metadata().economicExhausted() ? QUOTA_EXHAUSTED : RATE_LIMITED);
      default -> Optional.empty();
    };
  }

  private static CodedException failed(StudentKeyUse key, String reason, RuntimeException cause) {
    return new CodedException(CatalogCodes.LLM_STUDENT_KEY_FAILED,
        "Tu key de " + key.provider() + " no respondió. Revisala o quitala para seguir con la del curso.",
        Map.of("provider", key.provider(), "reason", reason), List.of(), cause);
  }

  /** @param system instrucciones del sistema
   * @param user pedido del alumno con su material
   * @param timeout plazo de la llamada */
  record Prompt(String system, String user, Duration timeout) { }
}
