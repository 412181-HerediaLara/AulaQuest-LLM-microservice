package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** Candidatos del Round Robin a partir de los clasificadores vigentes, ya
 * envueltos en el AI Gateway. Vuelve a envolver solo cuando la fuente entrega
 * otra lista (cambió la asignación), no en cada mensaje del chat. */
final class WrappedCandidates implements Supplier<List<ModerationClassifierCandidate>> {

  /** Clasificadores vigentes, en orden de prioridad. */
  private final Supplier<List<ModerationClassifierPort>> source;
  /** Cómo se corre un clasificador en el gateway. */
  private final UnaryOperator<ModerationClassifierPort> wrap;
  /** Última lista recibida y sus candidatos. */
  private volatile Snapshot last;

  /** @param sourceParam clasificadores vigentes
   * @param wrapParam envoltura en el gateway */
  WrappedCandidates(
      Supplier<List<ModerationClassifierPort>> sourceParam,
      UnaryOperator<ModerationClassifierPort> wrapParam) {
    this.source = sourceParam;
    this.wrap = wrapParam;
  }

  /** @return los candidatos de la lista vigente */
  @Override
  public List<ModerationClassifierCandidate> get() {
    List<ModerationClassifierPort> current = source.get();
    Snapshot snapshot = last;
    if (snapshot != null && snapshot.from().equals(current)) {
      return snapshot.candidates();
    }
    List<ModerationClassifierCandidate> candidates = current.stream()
        .map(c -> new ModerationClassifierCandidate(c.providerId(), wrap.apply(c)))
        .toList();
    last = new Snapshot(current, candidates);
    return candidates;
  }

  /** @param from lista de la fuente
   * @param candidates sus candidatos envueltos */
  private record Snapshot(
      List<ModerationClassifierPort> from, List<ModerationClassifierCandidate> candidates) { }
}
