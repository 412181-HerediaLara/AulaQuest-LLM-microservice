package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Intento con la key personal que un docente activó en el curso para una
 * función (decisión del 2026-10-24): se prueba antes que la del sistema y,
 * ante cualquier falla, la función sigue con la configuración de siempre. El
 * alumno no se queda sin la función por la key de un docente. */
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

  /** @param use función de la key personal
   * @return si la llamada en curso tiene una key usable para ese uso */
  public boolean available(PersonalKeyUse use) {
    return candidate(use).isPresent();
  }

  /** @param use función de la key personal
   * @param call invocación del modelo de la key
   * @return la respuesta con la key del docente, o vacío para seguir con el sistema */
  public Optional<ModelInvocationResult> attempt(PersonalKeyUse use, Call call) {
    var candidate = candidate(use).orElse(null);
    if (candidate == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(call.invoke(candidate));
    } catch (RuntimeException failure) {
      LOG.warn("AI Gateway function={} falló la key personal del curso ({}); sigue la del sistema",
          use.function(), failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private Optional<ModelCandidate> candidate(PersonalKeyUse use) {
    return personalKeys == null ? Optional.empty() : personalKeys.resolve(use, AiCallScope.current());
  }

  /** Invocación del modelo de la key personal por el Gateway. */
  @FunctionalInterface
  public interface Call {
    /** @param candidate modelo y key del docente
     * @return la respuesta validada */
    ModelInvocationResult invoke(ModelCandidate candidate);
  }
}
