package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Intento con la key personal que un docente activó en el curso para una
 * función (decisión del 2026-10-24): se prueba antes que la del sistema y, si
 * la llamada no generó (falla del proveedor o respuesta inválida), la función
 * sigue con la configuración de siempre. Un timeout o un resultado incierto no
 * se reintentan con la key de la plataforma. El alumno no se queda sin la
 * función por una key de un docente que no responde. */
public final class PersonalKeyAttempt {
  /** Sin activaciones: la función usa solo la configuración del sistema. */
  public static final PersonalKeyAttempt NONE = new PersonalKeyAttempt(null);

  /** Registro de la falla de la key, sin datos de la key. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalKeyAttempt.class);

  /** Activaciones de la key personal, o {@code null}. */
  private final PersonalKeyRouting personalKeys;

  /** @param personalKeysParam activaciones de la key personal, o {@code null} */
  public PersonalKeyAttempt(PersonalKeyRouting personalKeysParam) {
    this.personalKeys = personalKeysParam;
  }

  /** @param <T> respuesta de la función
   * @param use función de la key personal
   * @param call invocación del modelo de la key
   * @return la respuesta con la key del docente, o vacío para seguir con el sistema
   * @throws RuntimeException si la falla deja el resultado en duda o la
   *     activación no habilita esa key */
  public <T> Optional<T> attempt(PersonalKeyUse use, Call<T> call) {
    var candidate = candidate(use).orElse(null);
    return candidate == null ? Optional.empty() : attempt(candidate, use, call);
  }

  /** @param <T> respuesta de la función
   * @param candidate key elegida por el resolver
   * @param use función de la key personal
   * @param call invocación del modelo de la key
   * @return la respuesta, o vacío si no generó
   * @throws RuntimeException si el resultado queda en duda */
  public <T> Optional<T> attempt(ModelCandidate candidate, PersonalKeyUse use, Call<T> call) {
    try {
      return Optional.of(call.invoke(candidate));
    } catch (RuntimeException failure) {
      if (mustPropagate(failure)) {
        throw failure;
      }
      LOG.warn("AI Gateway function={} falló la key personal del curso ({}); sigue la del sistema",
          use.function(), failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  // Solo se cae al sistema cuando la llamada no generó nada. Un timeout o un
  // resultado incierto no se reintentan: el proveedor pudo haber generado y
  // cobrado, y repetir con la otra key duplicaría la inferencia. Una key no
  // admitida tampoco se tapa con la del sistema: es una activación rota. Un
  // rechazo de presupuesto no generó, así que sí cae al sistema.
  private static boolean mustPropagate(RuntimeException failure) {
    return failure instanceof ModelTimeoutException
        || failure instanceof InferenceOutcomeUnknownException
        || failure instanceof PersonalKeyNotAllowedException;
  }

  private Optional<ModelCandidate> candidate(PersonalKeyUse use) {
    return personalKeys == null ? Optional.empty() : personalKeys.resolve(use, AiCallScope.current());
  }

  /** Invocación del modelo de la key personal por el Gateway.
   * @param <T> respuesta de la función */
  @FunctionalInterface
  public interface Call<T> {
    /** @param candidate modelo y key del docente
     * @return la respuesta validada */
    T invoke(ModelCandidate candidate);
  }
}
