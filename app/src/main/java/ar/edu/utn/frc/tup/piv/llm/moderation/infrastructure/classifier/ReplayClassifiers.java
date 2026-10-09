package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;

/** Los dos clasificadores del perfil moderacion-fake: contestan al instante con
 * las respuestas reales ya grabadas de omni y del safeguard, con sus ids
 * reales. No son beans {@link ModerationClassifierPort}: el router los suma a
 * los reales con el mismo id. Los arma {@code ModerationRoundRobinConfig} en su
 * lugar. Un texto sin respuesta grabada hace fallar al proveedor, y la decisión
 * queda PENDING: nunca se inventa un veredicto. */
public final class ReplayClassifiers {

  /** Caracteres de la huella que se escriben al fallar; no revelan el texto. */
  private static final int HASH_PREFIX = 8;

  /** Safeguard y omni grabados, en ese orden. */
  private final List<ModerationClassifierPort> classifiers;

  /** @param llamaGuard respuestas grabadas del safeguard
   * @param omni respuestas grabadas de omni */
  public ReplayClassifiers(ReplayAnswers llamaGuard, ReplayAnswers omni) {
    this.classifiers = List.of(new Recorded(llamaGuard), new Recorded(omni));
  }

  /** @return los clasificadores grabados, listos para el router */
  public List<ModerationClassifierPort> all() {
    return classifiers;
  }

  /** Contesta con la respuesta grabada del proveedor, o falla si no la hay. */
  private static final class Recorded implements ModerationClassifierPort {
    /** Respuestas grabadas del proveedor. */
    private final ReplayAnswers answers;

    /** @param answersParam respuestas grabadas del proveedor */
    Recorded(ReplayAnswers answersParam) {
      this.answers = answersParam;
    }

    @Override
    public String providerId() {
      return answers.provider();
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      return answers
          .find(request.candidate())
          .orElseThrow(
              () ->
                  new IllegalStateException(
                      "Sin respuesta grabada de "
                          + answers.provider()
                          + " para el texto con huella "
                          + ContentHash.sha256(request.candidate()).substring(0, HASH_PREFIX)));
    }
  }
}
