package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;

/** Los dos clasificadores del perfil moderacion-fake: contestan al instante con
 * las respuestas reales ya grabadas de omni y del safeguard, con sus ids
 * reales. No son beans {@link ModerationClassifierPort}: el router los suma a
 * los reales con el mismo id. Los arma {@code ModerationRoundRobinConfig} en su
 * lugar. Un texto sin respuesta grabada se clasifica como limpio (severidad
 * BAJA, ALLOW): el fake nunca falla ni deja la decisión PENDING. */
public final class ReplayClassifiers {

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

  /** Contesta con la respuesta grabada del proveedor, o con una limpia si no la hay. */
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
          .orElseGet(() -> ClassificationResult.allow(answers.provider()));
    }
  }
}
