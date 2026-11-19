package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import java.time.Duration;
import java.util.Map;

/** Respuesta del cuaderno con la key del alumno: si falla no cae a la key del
 * docente ni a la del sistema, así nadie más paga; avisa con 424. */
final class StudentKeyReplies {
  /** Motivo cuando el proveedor no respondió a tiempo. */
  static final String TIMEOUT = "timeout";
  /** Motivo cuando el proveedor rechazó o falló la llamada. */
  static final String PROVIDER_ERROR = "provider_error";

  private StudentKeyReplies() { }

  /** @param models AI Gateway
   * @param prompt instrucciones, pedido y plazo
   * @param key key del alumno y modelo del curso
   * @return la respuesta del modelo */
  static ModelInvocationResult invoke(ModelInvocationService models, Prompt prompt, StudentKeyUse key) {
    try {
      return models.invokeAgentWithStudentKey(ModelFunction.AGENT,
          new ModelInvocationService.AgentPrompt(prompt.system(), prompt.user(), prompt.timeout()), key.call());
    } catch (ModelTimeoutException timeout) {
      throw failed(key, TIMEOUT, timeout);
    } catch (ModelUnavailableException | ProviderUnavailableException failure) {
      // Solo lo que falló del lado del proveedor culpa a la key; un error
      // nuestro sigue como 500.
      throw failed(key, PROVIDER_ERROR, failure);
    }
  }

  /** Genera con la key del alumno si responde con ella; si no, con la del curso.
   * @param models AI Gateway
   * @param prompt instrucciones, pedido y plazo
   * @param student alumno autenticado
   * @param key key del alumno, o {@code null} para la del curso
   * @return el texto del modelo, vacío si no devolvió nada */
  static String generate(ModelInvocationService models, Prompt prompt,
      ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity student, StudentKeyUse key) {
    var result = key != null ? invoke(models, prompt, key)
        : models.invokeWithActor(ModelFunction.AGENT, prompt.system(), prompt.user(), prompt.timeout(), student);
    return result != null && result.text() != null ? result.text() : "";
  }

  private static CodedException failed(StudentKeyUse key, String reason, RuntimeException cause) {
    return new CodedException(CatalogCodes.LLM_STUDENT_KEY_FAILED,
        "Tu key de " + key.provider() + " no respondió. Revisala o quitala para seguir con la del curso.",
        Map.of("provider", key.provider(), "reason", reason), java.util.List.of(), cause);
  }

  /** @param system instrucciones del sistema
   * @param user pedido del alumno con su material
   * @param timeout plazo de la llamada */
  record Prompt(String system, String user, Duration timeout) { }
}
