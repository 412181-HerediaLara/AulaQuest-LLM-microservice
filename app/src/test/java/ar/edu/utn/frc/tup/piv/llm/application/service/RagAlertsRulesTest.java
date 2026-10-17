package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Valida las reglas de alerta Prometheus del RAG (HU #4008, tarea #4011): que
 * existan las tres alertas del enunciado y que apunten a las métricas reales de
 * {@link RagMetrics} (nombres de Prometheus derivados de las constantes). */
class RagAlertsRulesTest {

  private static final String ALERTS =
      "docs/05-operacion-y-despliegue/02-observabilidad/alertas/rag-alerts.yml";

  /** Convierte el nombre Micrometer en el nombre de serie de Prometheus. */
  private static String prometheusName(String micrometer) {
    return micrometer.replace('.', '_');
  }

  @Test
  @SuppressWarnings("unchecked")
  void declaresTheRequiredRulesOverTheRealMetrics() throws IOException {
    Map<String, Object> document = load(repoRoot().resolve(ALERTS));
    List<Map<String, Object>> groups = (List<Map<String, Object>>) document.get("groups");
    assertThat(groups).hasSize(1);
    Map<String, Object> group = groups.get(0);
    assertThat(group.get("name")).isEqualTo("rag-ingestion");

    List<Map<String, Object>> rules = (List<Map<String, Object>>) group.get("rules");
    Map<String, String> expressions = new TreeMap<>();
    for (Map<String, Object> rule : rules) {
      expressions.put((String) rule.get("alert"), (String) rule.get("expr"));
      assertThat(rule.get("for")).isNotNull();
      assertThat((Map<String, Object>) rule.get("labels")).containsKey("severity");
    }

    assertThat(expressions)
        .containsKeys(
            "RagHighIngestionFailureRate", "RagCoursesEventsRejectedForTraceparent",
            "RagCoursesEventsDeadLettered",
            "RagRetrievalHighLatency", "RagWorkerStalled",
            "RagMaterialMetricDetailSaturated", "RagMaterialIndexingFailed",
            "RagMaterialResultMissing", "RagMaterialResultOutboxDelayed",
            "RagIngestionObservationUnhealthy");

    assertThat(expressions.get("RagHighIngestionFailureRate"))
        .contains(
            prometheusName(RagMetrics.INGESTION_FAILURES) + "_total",
            prometheusName(RagMetrics.INGESTION_JOB_TRANSITIONS) + "_total");
    assertThat(expressions.get("RagCoursesEventsRejectedForTraceparent"))
        .contains(
            "increase(" + prometheusName(RagMetrics.EVENTS_REJECTED) + "_total",
            "reason=\"traceparent\"");
    assertThat(expressions.get("RagCoursesEventsDeadLettered"))
        .contains(
            "increase(" + prometheusName(RagMetrics.EVENTS_REJECTED) + "_total",
            "reason!=\"traceparent\"");
    assertThat(expressions.get("RagRetrievalHighLatency"))
        .contains(prometheusName(RagMetrics.RETRIEVAL_DURATION) + "_seconds_bucket");
    // El stall exige trabajo RUNNING Y ausencia de transiciones terminales: una cola
    // ocupada pero sana (con jobs que terminan) no debe disparar la alerta.
    assertThat(expressions.get("RagWorkerStalled"))
        .contains(
            prometheusName(RagMetrics.INGESTION_RUNNING) + " > 0",
            "increase(" + prometheusName(RagMetrics.INGESTION_JOB_TRANSITIONS) + "_total",
            "or vector(0)");
    assertThat(expressions.get("RagMaterialMetricDetailSaturated"))
        .contains(
            "increase(" + prometheusName(RagMetrics.MATERIAL_DETAIL_OMITTED) + "_total",
            "reason=\"capacity\"");
    assertThat(expressions.get("RagMaterialIndexingFailed"))
        .contains(prometheusName(RagMetrics.MATERIAL_RESULTS) + "_total", "failure_reason");
    assertThat(expressions.get("RagMaterialResultMissing"))
        .contains(prometheusName(RagMetrics.OBSERVATION_MISSING));
    assertThat(expressions.get("RagMaterialResultOutboxDelayed"))
        .contains(prometheusName(RagMetrics.OBSERVATION_OUTBOX_DELAYED));
    assertThat(expressions.get("RagIngestionObservationUnhealthy"))
        .contains(prometheusName(RagMetrics.OBSERVATION_HEALTH));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return (Map<String, Object>) new Yaml().load(in);
    }
  }

  /** Sube desde el directorio de trabajo hasta la raíz del repositorio. */
  private static Path repoRoot() {
    for (Path directory = Path.of("").toAbsolutePath();
        directory != null;
        directory = directory.getParent()) {
      if (Files.exists(directory.resolve(ALERTS))) {
        return directory;
      }
    }
    throw new IllegalStateException(
        "No se encontró la raíz del repo desde " + Path.of("").toAbsolutePath());
  }
}
