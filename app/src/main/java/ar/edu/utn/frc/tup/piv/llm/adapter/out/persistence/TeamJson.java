package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import java.util.LinkedHashMap;
import java.util.Map;

/** Pasa la evidencia del equipo de una duda a su forma en JSONB y de vuelta:
 * por dimensión {@code {"a": {level, score, quote}, "b": {...}, "arbiter":
 * {decision, rule, reason}}}, que es lo que el front lee como
 * {@code ai_doubt.team}. */
final class TeamJson {
  private TeamJson() { }

  static Map<String, Object> write(DoubtTeamEvidence team) {
    Map<String, Object> out = new LinkedHashMap<>();
    team.dimensions().forEach((key, dimension) -> {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("a", side(dimension.a()));
      if (dimension.b() != null) {
        entry.put("b", side(dimension.b()));
      }
      if (dimension.arbiter() != null) {
        Map<String, Object> arbiter = new LinkedHashMap<>();
        arbiter.put("decision", dimension.arbiter().decision());
        arbiter.put("rule", dimension.arbiter().rule());
        arbiter.put("reason", dimension.arbiter().reason());
        entry.put("arbiter", arbiter);
      }
      out.put(key, entry);
    });
    return out;
  }

  static DoubtTeamEvidence read(Map<String, Object> raw) {
    Map<String, DoubtTeamEvidence.Dimension> dimensions = new LinkedHashMap<>();
    raw.forEach((key, value) -> {
      Map<?, ?> entry = (Map<?, ?>) value;
      dimensions.put(key, new DoubtTeamEvidence.Dimension(
          side(entry.get("a")), side(entry.get("b")), arbiter(entry.get("arbiter"))));
    });
    return new DoubtTeamEvidence(dimensions);
  }

  private static Map<String, Object> side(DoubtTeamEvidence.Side side) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("level", side.level());
    out.put("score", side.score());
    out.put("quote", side.quote());
    return out;
  }

  private static DoubtTeamEvidence.Side side(Object raw) {
    if (!(raw instanceof Map<?, ?> map)) {
      return null;
    }
    return new DoubtTeamEvidence.Side(String.valueOf(map.get("level")),
        ((Number) map.get("score")).intValue(), String.valueOf(map.get("quote")));
  }

  private static DoubtTeamEvidence.Arbiter arbiter(Object raw) {
    if (!(raw instanceof Map<?, ?> map)) {
      return null;
    }
    return new DoubtTeamEvidence.Arbiter(String.valueOf(map.get("decision")),
        map.get("rule") == null ? null : String.valueOf(map.get("rule")),
        map.get("reason") == null ? null : String.valueOf(map.get("reason")));
  }
}
