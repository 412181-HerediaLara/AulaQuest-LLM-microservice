package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.Objects;
import java.util.UUID;

/**
 * Lo que el docente eligió calibrar en la plataforma: el curso entero o un
 * desafío puntual. Manda sobre lo que el archivo del agente diga de sí mismo.
 *
 * @param kind curso o desafío
 * @param challengeId desafío elegido; nulo si es el curso entero
 */
public record BundleTarget(BundleKind kind, UUID challengeId) {
  /** Valida que un desafío elegido traiga su id y un curso no. */
  public BundleTarget {
    Objects.requireNonNull(kind, "kind");
    if ((kind == BundleKind.CHALLENGE) != (challengeId != null)) {
      throw new IllegalArgumentException("challengeId va si y solo si el destino es un desafío");
    }
  }

  /** @return el destino "el curso completo" */
  public static BundleTarget course() {
    return new BundleTarget(BundleKind.COURSE, null);
  }

  /**
   * @param challengeId desafío elegido
   * @return el destino de ese desafío
   */
  public static BundleTarget challenge(UUID challengeId) {
    return new BundleTarget(BundleKind.CHALLENGE, challengeId);
  }
}
