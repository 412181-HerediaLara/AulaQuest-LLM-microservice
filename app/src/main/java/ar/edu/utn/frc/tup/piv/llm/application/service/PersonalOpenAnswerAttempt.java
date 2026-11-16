package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Optional;
import java.util.function.Function;

/** Intento del corrector de abiertas con la key personal del docente, antes
 * del modelo del sistema (ADR-029). Prueba la key de {@code open_answer_grader}
 * y, solo si el curso no tiene modelo propio del corrector, la del evaluador:
 * en ese caso el corrector usa el modelo del evaluador. Si la primera key falla
 * sin generar y no hay modelo propio, la segunda key es un intento distinto (y
 * puede cobrarse aparte). */
public final class PersonalOpenAnswerAttempt {
  /** Sin activaciones: el corrector usa solo la configuración del sistema. */
  public static final PersonalOpenAnswerAttempt NONE = new PersonalOpenAnswerAttempt(null);

  /** Intento con la key personal, o {@code null}. */
  private final PersonalKeyAttempt keys;

  /** @param keysParam intento con la key personal, o {@code null} */
  public PersonalOpenAnswerAttempt(PersonalKeyAttempt keysParam) {
    this.keys = keysParam;
  }

  /** @param <T> evaluación del corrector
   * @param ownGraderModel si el curso tiene un modelo propio del corrector
   * @param chosen key personal que el resolver elige para un uso
   * @param grader invocación con la key de {@code open_answer_grader}
   * @param evaluator invocación con la key del evaluador
   * @return la evaluación con la key del docente, o vacío para seguir con el sistema */
  public <T> Optional<T> attempt(boolean ownGraderModel, Function<PersonalKeyUse, Optional<ModelCandidate>> chosen,
      Function<ModelCandidate, T> grader, Function<ModelCandidate, T> evaluator) {
    if (keys == null) {
      return Optional.empty();
    }
    var personal = chosen.apply(PersonalKeyUse.OPEN_ANSWER_GRADER)
        .flatMap(candidate -> keys.attempt(candidate, PersonalKeyUse.OPEN_ANSWER_GRADER, grader::apply));
    if (personal.isPresent() || ownGraderModel) {
      return personal;
    }
    return chosen.apply(PersonalKeyUse.EVALUATOR)
        .flatMap(candidate -> keys.attempt(candidate, PersonalKeyUse.EVALUATOR, evaluator::apply));
  }
}
