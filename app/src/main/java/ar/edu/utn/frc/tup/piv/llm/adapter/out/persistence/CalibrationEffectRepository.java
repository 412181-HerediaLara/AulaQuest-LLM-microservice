package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC del efecto de una calibración. La organización sale de la propia
 * corrida, porque esto se ejecuta en el hilo del worker, sin pedido HTTP. */
@Repository
public class CalibrationEffectRepository implements CalibrationEffectPort {
  /** Organización de una corrida: la suya o la de la credencial de su deployment. */
  private static final String RUN_ORGANIZATION =
      "coalesce(r.organization_id, (select c.organization_id from llm.model_deployments d"
          + " join llm.provider_credentials c on c.id = d.credential_id where d.id = r.model_deployment_id))";
  /** Forma de las notas guardadas. */
  private static final TypeReference<Map<String, Integer>> SCORES_TYPE = new TypeReference<>() { };
  /** Serializador del efecto y de las notas. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC */
  public CalibrationEffectRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Baseline> findBaselines(UUID runId, Collection<String> hashes) {
    if (hashes.isEmpty()) {
      return Map.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(hashes.size(), "?"));
    List<Object> args = new java.util.ArrayList<>();
    args.add(runId);
    args.addAll(hashes);
    Map<String, Baseline> found = new LinkedHashMap<>();
    jdbc.query("select b.input_hash, b.scores::text as scores, b.doubtful"
        + " from llm.calibration_effect_baselines b join llm.calibration_runs r on r.id = ?"
        + " where b.organization_id = " + RUN_ORGANIZATION + " and b.input_hash in (" + placeholders + ")",
        rs -> {
          found.put(rs.getString("input_hash"), new Baseline(readScores(rs.getString("scores")),
              rs.getBoolean("doubtful")));
        }, args.toArray());
    return Map.copyOf(found);
  }

  /** {@inheritDoc} */
  @Override
  public void saveBaseline(UUID runId, String hash, Baseline baseline) {
    jdbc.update("insert into llm.calibration_effect_baselines"
        + " (organization_id, input_hash, scores, doubtful, source_run_id)"
        + " select " + RUN_ORGANIZATION + ", ?, cast(? as jsonb), ?, r.id"
        + " from llm.calibration_runs r where r.id = ? on conflict do nothing",
        hash, write(baseline.scores()), baseline.doubtful(), runId);
  }

  /** {@inheritDoc} */
  @Override
  public void recordEffect(UUID runId, CalibrationEffect.Result effect) {
    jdbc.update("update llm.calibration_runs set inference_policy ="
        + " coalesce(inference_policy, '{}'::jsonb) || jsonb_build_object('effect', cast(? as jsonb))"
        + " where id = ?", write(view(effect)), runId);
  }

  /** {@inheritDoc} */
  @Override
  public void recordNewCasesEffect(UUID runId, CalibrationEffect.Result effect) {
    jdbc.update("update llm.calibration_runs set inference_policy ="
        + " jsonb_set(coalesce(inference_policy, '{}'::jsonb), '{effect,newCases}', cast(? as jsonb), true)"
        + " where id = ? and inference_policy -> 'effect' is not null", write(view(effect)), runId);
  }

  private static Map<String, Object> view(CalibrationEffect.Result effect) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("with", view(effect.withPackage()));
    view.put("without", view(effect.withoutPackage()));
    view.put("difference", effect.difference());
    view.put("verdict", effect.verdict().name());
    return view;
  }

  private static Map<String, Object> view(CalibrationEffect.Measurement measurement) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("distance", measurement.distance());
    view.put("levelAgreement", measurement.levelAgreement());
    return view;
  }

  /** Lee el efecto guardado en una corrida.
   * @param stored JSON de {@code inference_policy.effect}
   * @return el efecto, o nulo si no se puede leer */
  static CalibrationEffect.Result readEffect(String stored) {
    try {
      JsonNode node = JSON.readTree(stored);
      return new CalibrationEffect.Result(measurement(node.path("with")), measurement(node.path("without")),
          node.path("difference").decimalValue(), CalibrationEffect.Verdict.valueOf(node.path("verdict").asText()));
    } catch (JsonProcessingException | IllegalArgumentException unreadable) {
      return null;
    }
  }

  private static CalibrationEffect.Measurement measurement(JsonNode node) {
    JsonNode agreement = node.path("levelAgreement");
    return new CalibrationEffect.Measurement(node.path("distance").decimalValue(),
        agreement.isNumber() ? agreement.decimalValue() : null);
  }

  private static Map<String, Integer> readScores(String stored) {
    try {
      return JSON.readValue(stored, SCORES_TYPE);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("scores inválidos", e);
    }
  }

  private static String write(Object value) {
    try {
      return JSON.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el efecto", e);
    }
  }
}
