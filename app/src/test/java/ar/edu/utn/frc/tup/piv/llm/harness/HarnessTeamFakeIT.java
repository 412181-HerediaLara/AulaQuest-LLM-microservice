package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.FakeBehavior;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.GoldenKind;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Team;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Variant;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * El arnés mide al equipo completo con el proveedor falso (sin llamadas reales, sin cuota): da de alta B y el
 * árbitro, calibra por el camino real y comprueba que las tres funciones se usaron y que el reporte y los
 * {@code cases-*.json} traen la decisión del equipo por caso.
 */
class HarnessTeamFakeIT extends CalibrationHarnessSupport {

  private static final Path OUT = Path.of("target", "harness-team-it");
  private static final String SET = "course-recursion";
  private static final int CASES_PER_SET = 5;
  /** Porcentaje de dimensiones en que el B falso lee otro nivel que A: con 15 dimensiones hay desacuerdos de sobra. */
  private static final int DISAGREE = 40;
  private static final int DOUBT = 25;

  @Test
  void elEquipoUsaLasTresFuncionesYElReporteTraeLaDecisionPorCaso() throws Exception {
    clean(OUT);
    HarnessSettings settings = new HarnessSettings("harness-fake-evaluator", List.of(new Variant(false)), 1,
        3_000, Provider.FAKE, GoldenKind.TEACHER, OUT.resolve("checkpoint.json"), List.of(SET), 3, OUT, 42L,
        new FakeBehavior(3, 0, 0, 0), 1, HarnessSettings.DEFAULT_PROPOSAL_TIMEOUT_MINUTES,
        HarnessSettings.GeneratorOptions.defaults(),
        new Team(true, Team.FAKE_MODEL_B, Team.FAKE_MODEL_ARBITER, DISAGREE, DOUBT));

    runTanda(settings);

    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(settings.checkpoint());
    assertThat(checkpoint.runs()).hasSize(1);
    HarnessTeamStats team = checkpoint.runs().get(0).team();
    assertThat(team).isNotNull();
    assertThat(team.cases()).isEqualTo(CASES_PER_SET);
    assertThat(team.callsA()).as("llamadas de A").isPositive();
    assertThat(team.callsB()).as("llamadas de B").isPositive();
    assertThat(team.callsArbiter()).as("llamadas del árbitro").isPositive();
    assertThat(team.agreed() + team.chosen() + team.doubt()).isEqualTo(CASES_PER_SET);
    assertThat(team.soloA()).isZero();
    assertThat(checkpoint.runs().get(0).calls()).isEqualTo(team.totalCalls());

    String report;
    try (Stream<Path> files = Files.list(OUT)) {
      report = Files.readString(files.filter(file -> file.getFileName().toString().startsWith("harness-medicion-"))
          .findFirst().orElseThrow());
    }
    assertThat(report).contains("## Equipo de evaluación", "Árbitro (CHOSEN)", "Duda (DOUBT)",
        "B = " + Team.FAKE_MODEL_B, "árbitro = " + Team.FAKE_MODEL_ARBITER, "Llamadas/caso B");

    JsonNode cases = casesFile();
    assertThat(cases.path("team").asBoolean()).isTrue();
    assertThat(cases.path("cases")).hasSize(CASES_PER_SET);
    cases.path("cases").forEach(entry -> {
      assertThat(entry.path("status").asText()).isIn("AGREEMENT", "CHOSEN", "DOUBT");
      assertThat(entry.path("dimensions")).isNotEmpty();
      assertThat(entry.path("dimensions").get(0).path("a").path("level").asText()).isNotBlank();
      assertThat(entry.path("dimensions").get(0).path("b").path("level").asText()).isNotBlank();
      // B respondió: ninguna duda viene de que B no estuviera disponible (por ejemplo, key rechazada como ajena).
      assertThat(entry.path("dimensions").toString()).doesNotContain("El evaluador B no devolvió");
    });
  }

  private static JsonNode casesFile() throws IOException {
    try (Stream<Path> files = Files.list(OUT)) {
      Path file = files.filter(candidate -> candidate.getFileName().toString().startsWith("cases-"))
          .findFirst().orElseThrow(() -> new AssertionError("No se escribió el cases-*.json"));
      return new ObjectMapper().readTree(file.toFile());
    }
  }

  private static void clean(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (Stream<Path> walk = Files.walk(dir)) {
        for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
          Files.delete(path);
        }
      }
    }
  }
}
