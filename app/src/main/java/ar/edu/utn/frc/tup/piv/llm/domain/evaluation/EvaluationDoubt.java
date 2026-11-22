package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** @param identity intento dudoso y evaluación publicada que se retiene
 * @param scope organización, curso, desafío y calibración del intento
 * @param evidence notas de cada repetición y dimensiones en desacuerdo
 * @param timing momento del registro y vencimiento de la retención
 * @param state estado de la duda
 * @param resolution cómo se resolvió, nula mientras está en revisión */
public record EvaluationDoubt(
    Identity identity,
    Scope scope,
    Evidence evidence,
    Timing timing,
    EvaluationDoubtState state,
    Resolution resolution) {

  /** Cantidad mínima de repeticiones que hace falta para dudar. */
  public static final int MIN_REPETITIONS = 2;
  /** Nota máxima, de las repeticiones y de cada dimensión. */
  public static final int MAX_SCORE = 100;

  /** Valida las invariantes de la duda. */
  public EvaluationDoubt {
    Objects.requireNonNull(identity, "identity");
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(evidence, "evidence");
    Objects.requireNonNull(timing, "timing");
    Objects.requireNonNull(state, "state");
    if ((state == EvaluationDoubtState.UNDER_REVIEW) != (resolution == null)) {
      throw new IllegalArgumentException("Only an open doubt lacks a resolution");
    }
    if (resolution != null) {
      resolution.validateFor(state);
    }
  }

  /** Duda abierta: la nota queda retenida hasta el vencimiento.
   * @param identity intento y evaluación retenida
   * @param scope organización, curso, desafío y calibración
   * @param evidence repeticiones y dimensiones en desacuerdo
   * @param timing registro y vencimiento de la retención
   * @return la duda en revisión */
  public static EvaluationDoubt underReview(
      Identity identity, Scope scope, Evidence evidence, Timing timing) {
    return new EvaluationDoubt(
        identity, scope, evidence, timing, EvaluationDoubtState.UNDER_REVIEW, null);
  }

  /** Duda que no se retuvo porque ya no quedaba margen: nace resuelta.
   * @param identity intento y evaluación publicada
   * @param scope organización, curso, desafío y calibración
   * @param evidence repeticiones y dimensiones en desacuerdo
   * @param createdAt momento del registro, también el de la resolución
   * @return la duda sin retención */
  public static EvaluationDoubt notHeld(
      Identity identity, Scope scope, Evidence evidence, Instant createdAt) {
    return new EvaluationDoubt(
        identity, scope, evidence, new Timing(createdAt, createdAt),
        EvaluationDoubtState.NOT_HELD, new Resolution(createdAt, null, null));
  }

  /** Resuelve la duda hacia un estado destino.
   * @param target estado destino
   * @param outcome momento, docente y corrección de la resolución
   * @return la duda resuelta
   * @throws IllegalStateException si la transición no es válida
   * @throws IllegalArgumentException si la resolución no cumple el destino */
  public EvaluationDoubt resolve(EvaluationDoubtState target, Resolution outcome) {
    if (!state.canTransitionTo(target)) {
      throw new IllegalStateException("Invalid doubt transition: " + state + " -> " + target);
    }
    return new EvaluationDoubt(identity, scope, evidence, timing, target, outcome);
  }

  /** @param now instante de comparación
   * @return {@code true} si la duda está abierta y su plazo ya venció */
  public boolean isDue(Instant now) {
    return state == EvaluationDoubtState.UNDER_REVIEW && !timing.releaseDueAt().isAfter(now);
  }

  /** @return intento dudoso */
  public UUID attemptId() {
    return identity.attemptId();
  }

  /** @return evaluación publicada que se retiene */
  public UUID evaluationId() {
    return identity.evaluationId();
  }

  /** @return notas de cada repetición */
  public List<Repetition> repetitions() {
    return evidence.repetitions();
  }

  /** @return dimensiones en que las repeticiones no coinciden */
  public List<String> disagreeingDimensions() {
    return evidence.disagreeingDimensions();
  }

  /** @return lo que dijo cada miembro del equipo, o nulo si no corrió */
  public DoubtTeamEvidence team() {
    return evidence.team();
  }

  /** @return momento en que vence la retención */
  public Instant releaseDueAt() {
    return timing.releaseDueAt();
  }

  /** @return momento en que se registró la duda */
  public Instant createdAt() {
    return timing.createdAt();
  }

  /** @param attemptId intento dudoso
   * @param evaluationId evaluación publicada */
  public record Identity(UUID attemptId, UUID evaluationId) {
    /** Valida que estén los dos identificadores. */
    public Identity {
      Objects.requireNonNull(attemptId, "attemptId");
      Objects.requireNonNull(evaluationId, "evaluationId");
    }
  }

  /** @param organizationId organización dueña del curso
   * @param courseCohortId cohorte del intento, clave de partición
   * @param challengeId desafío evaluado, si lo hay
   * @param calibrationRunId calibración con que se evaluó, si se conoce */
  public record Scope(
      UUID organizationId, UUID courseCohortId, UUID challengeId, UUID calibrationRunId) {
    /** Valida los datos obligatorios del alcance. */
    public Scope {
      Objects.requireNonNull(organizationId, "organizationId");
      Objects.requireNonNull(courseCohortId, "courseCohortId");
    }
  }

  /** @param repetitions notas de cada repetición, al menos dos
   * @param disagreeingDimensions dimensiones en desacuerdo
   * @param team lo que dijo cada miembro del equipo por dimensión, o nulo si
   *     la duda no sale del equipo */
  public record Evidence(List<Repetition> repetitions, List<String> disagreeingDimensions,
      DoubtTeamEvidence team) {
    /** Evidencia sin el detalle del equipo.
     * @param repetitionsParam notas de cada repetición
     * @param disagreeingParam dimensiones en desacuerdo */
    public Evidence(List<Repetition> repetitionsParam, List<String> disagreeingParam) {
      this(repetitionsParam, disagreeingParam, null);
    }

    /** Copia las listas y exige las repeticiones mínimas. */
    public Evidence {
      repetitions = repetitions == null ? List.of() : List.copyOf(repetitions);
      disagreeingDimensions =
          disagreeingDimensions == null ? List.of() : List.copyOf(disagreeingDimensions);
      if (repetitions.size() < MIN_REPETITIONS) {
        throw new IllegalArgumentException(
            "A doubt needs at least " + MIN_REPETITIONS + " repetitions");
      }
      if (disagreeingDimensions.stream().anyMatch(Objects::isNull)) {
        throw new IllegalArgumentException("A disagreeing dimension cannot be null");
      }
    }
  }

  /** @param createdAt momento en que se registró la duda
   * @param releaseDueAt momento en que vence la retención */
  public record Timing(Instant createdAt, Instant releaseDueAt) {
    /** Valida que estén los dos momentos. */
    public Timing {
      Objects.requireNonNull(createdAt, "createdAt");
      Objects.requireNonNull(releaseDueAt, "releaseDueAt");
    }
  }

  /** @param finalScore nota final de la repetición, de 0 a 100
   * @param dimensions nota de cada dimensión por clave, de 0 a 100 */
  public record Repetition(int finalScore, Map<String, Integer> dimensions) {
    /** Valida los rangos y copia el mapa. */
    public Repetition {
      if (finalScore < 0 || finalScore > MAX_SCORE) {
        throw new IllegalArgumentException("finalScore must be between 0 and 100");
      }
      dimensions = dimensions == null ? Map.of() : Map.copyOf(dimensions);
      dimensions.forEach((key, score) -> {
        if (score < 0 || score > MAX_SCORE) {
          throw new IllegalArgumentException("dimension score must be in 0..100: " + key);
        }
      });
    }
  }

  /** @param resolvedAt momento de la resolución
   * @param resolvedBy docente que resolvió, solo si confirmó o corrigió
   * @param correctionId corrección registrada, solo si se corrigió */
  public record Resolution(Instant resolvedAt, UUID resolvedBy, UUID correctionId) {
    /** Valida que haya momento de resolución. */
    public Resolution {
      Objects.requireNonNull(resolvedAt, "resolvedAt");
    }

    /** Exige lo que pide el estado destino: docente y corrección.
     * @param target estado en que queda la duda */
    void validateFor(EvaluationDoubtState target) {
      if (target.resolvedByTeacher() != (resolvedBy != null)) {
        throw new IllegalArgumentException(
            "resolvedBy is required exactly when a teacher resolves: " + target);
      }
      if ((target == EvaluationDoubtState.CORRECTED) != (correctionId != null)) {
        throw new IllegalArgumentException(
            "correctionId is required exactly when the score is corrected: " + target);
      }
    }
  }
}
