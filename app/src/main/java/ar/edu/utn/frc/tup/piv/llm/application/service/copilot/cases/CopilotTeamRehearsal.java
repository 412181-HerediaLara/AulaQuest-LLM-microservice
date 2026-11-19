package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Traduce los resultados de calibración al contrato del ensayo del copiloto. */
public final class CopilotTeamRehearsal {
  private CopilotTeamRehearsal() { }

  /** Notas decididas y detalle del equipo.
   * @param scores notas definitivas, sin dimensiones en duda
   * @param detail detalle público del equipo */
  public record Result(Map<String, Integer> scores, ObjectNode detail) { }

  /** @param outcomes resultados del equipo en orden de rúbrica
   * @param mapper serializador del detalle
   * @return notas definitivas y detalle del equipo */
  public static Result from(List<TeamDimensionOutcome> outcomes, ObjectMapper mapper) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    ObjectNode detail = mapper.createObjectNode();
    var dimensions = detail.putArray("dimensions");
    boolean differences = false;
    for (TeamDimensionOutcome outcome : outcomes) {
      ObjectNode dimension = dimensions.addObject().put("key", outcome.dimension());
      String resolution = switch (outcome.resolution()) {
        case AGREED -> "AGREED";
        case ARBITER_A, ARBITER_B -> "ARBITER_RESOLVED";
        case DOUBT -> "DOUBT";
        case SOLO_A -> throw new IllegalArgumentException("El ensayo requiere el equipo completo");
      };
      dimension.put("outcome", resolution);
      differences |= !"AGREED".equals(resolution);
      if (outcome.a() != null) {
        dimension.put("primary", outcome.a().score());
      }
      if (outcome.b() != null) {
        dimension.put("secondary", outcome.b().score());
      }
      switch (outcome.resolution()) {
        case ARBITER_A -> dimension.put("chosen", "PRIMARY");
        case ARBITER_B -> dimension.put("chosen", "SECONDARY");
        default -> { }
      }
      if (outcome.arbiter() != null && outcome.arbiter().rule() != null) {
        dimension.put("rule", outcome.arbiter().rule());
      }
      if (!outcome.doubtful() && outcome.score() != null) {
        dimension.put("final", outcome.score());
        scores.put(outcome.dimension(), outcome.score());
      }
    }
    detail.put("has_differences", differences);
    return new Result(Map.copyOf(scores), detail);
  }
}
