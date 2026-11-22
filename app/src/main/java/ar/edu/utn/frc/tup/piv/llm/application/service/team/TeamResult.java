package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

// Lo que dejó el equipo: la nota por dimensión que se publica (la de A, con el
// lado que eligió el árbitro donde difirieron); la nota final de A si ninguna
// dimensión salió de B (nulo: se calcula de las dimensiones); la explicación;
// la respuesta de A que da la procedencia; la duda (nulo si es firme); y los
// miembros que no participaron, con la causa. `//` y no Javadoc: PMD CommentSize.
public record TeamResult(
    Map<String, Integer> published,
    Integer overall,
    Explanation explanation,
    ModelInvocationResult model,
    Doubt doubt,
    List<String> degraded) {

  /** Copias defensivas. */
  public TeamResult {
    published = Map.copyOf(published);
    degraded = List.copyOf(degraded);
  }

  /** @return si la nota quedó en duda y se retiene */
  public boolean doubtful() {
    return doubt != null;
  }

  /** @param justifications cita que respalda cada dimensión publicada
   * @param confidence confianza de 0.00 a 1.00 */
  public record Explanation(Map<String, String> justifications, BigDecimal confidence) {
    /** Copia defensiva. */
    public Explanation {
      justifications = Map.copyOf(justifications);
    }
  }

  /** @param repetitions repeticiones válidas de A, con su nota final
   * @param dimensions dimensiones en desacuerdo, en el orden de la rúbrica
   * @param team lo que dijo cada miembro por dimensión */
  public record Doubt(List<StagedScoringRule.Repetition> repetitions, List<String> dimensions,
      DoubtTeamEvidence team) {
    /** Copias defensivas. */
    public Doubt {
      repetitions = List.copyOf(repetitions);
      dimensions = List.copyOf(dimensions);
    }
  }
}
