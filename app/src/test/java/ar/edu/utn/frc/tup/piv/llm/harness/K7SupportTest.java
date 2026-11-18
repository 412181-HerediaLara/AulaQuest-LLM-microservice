package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class K7SupportTest {

  private static final K7Budget BUDGET = new K7Budget(new HarnessBudget(5, 2, 1, 5), 9);

  @Test
  void theWorstCaseOfAJourneyAddsChatGenerationRehearsalAndCalibrationWithMargin() {
    // chat 9 × 2 + ensayo 5 + generar 5 × 3 × 2 + calibrar 5 × 5 = 78; con 20 % de margen, 94.
    assertThat(BUDGET.journeyWorstCase()).isEqualTo(78);
    assertThat(BUDGET.journeyReserve()).isEqualTo(94);
    assertThat(BUDGET.safeJourneys(400)).isEqualTo(4);
    assertThat(BUDGET.describe()).contains("94 llamadas");
  }

  @Test
  void aJourneyOnlyStartsIfItsWorstCaseFitsInWhatIsLeft() {
    assertThat(BUDGET.fits(0, 400, 0)).isTrue();
    assertThat(BUDGET.fits(306, 400, 0)).isTrue();
    assertThat(BUDGET.fits(307, 400, 0)).isFalse();
    assertThat(BUDGET.fits(400, 400, 0)).isFalse();
    assertThat(BUDGET.fits(0, 400, 330)).isFalse();
  }

  @Test
  void theCheckpointKeepsTheSpendAndOnlyFinishedJourneys(@TempDir Path dir) {
    Path file = dir.resolve("sub/k7.json");
    K7Checkpoint checkpoint = K7Checkpoint.load(file);
    assertThat(checkpoint.spent()).isZero();
    checkpoint.spent(42);
    checkpoint.finish(result("a", K7Result.COMPLETED));
    checkpoint.finish(result("b", K7Result.NOT_RUN));

    K7Checkpoint reloaded = K7Checkpoint.load(file);
    assertThat(reloaded.spent()).isEqualTo(42);
    assertThat(reloaded.finished("a")).isNotNull();
    assertThat(reloaded.finished("a").cases()).hasSize(1);
    assertThat(reloaded.finished("b")).as("un recorrido que no corrió se repite al reanudar").isNull();
  }

  @Test
  void theReportListsTheJourneysTheFindingsAndTheRealCommand() {
    K7Settings settings = new K7Settings(Provider.REAL, "deepseek-v4.1-flash", 400, Path.of("x"), Path.of("y"), 1,
        new HarnessSettings.FakeBehavior(0, 0, 0, 0), K7Scripts.ALL_IDS);
    K7Result done = result("recursion-python", K7Result.COMPLETED);
    K7Result skipped = K7Result.notRun("poo-java", "POO", "no entra", 94);

    String report = K7Report.render(new K7Report.Header("2026-11-17", settings, BUDGET.describe(), 55, 0,
        "Corte por tope"), List.of(done, skipped)) + K7Report.realRunSection(BUDGET, settings);

    assertThat(report).contains("| recursion-python | COMPLETED | 3 |", "| poo-java | NOT_RUN |", "## Hallazgos",
        "ediciones manuales", "-Dk7=true -Dk7.provider=real -Dk7.maxCalls=400", "OPENCODE_API_KEY",
        "~/wt/cop-k7/.harness", "a revisar");
    assertThat(K7Report.percentile(List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L), 50)).isEqualTo(50);
    assertThat(K7Report.percentile(List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L), 90)).isEqualTo(90);
    assertThat(K7Report.percentile(List.of(), 90)).isZero();
  }

  @Test
  void theFakeCopilotAnswersEachStageAndMisbehavesOnPurpose() throws IOException {
    ObjectMapper json = new ObjectMapper();
    K7Script good = K7Scripts.of(K7Scripts.RECURSION);
    String focus = prompt("FOCUS", "{\"dimensions\":[]}");
    JsonNode reply = json.readTree(new K7FakeCopilot(good).apply(focus));
    assertThat(reply.path("patch")).hasSize(3);
    assertThat(reply.path("patch").get(0).path("op").asText()).isEqualTo("upsert_dimension");

    assertThat(json.readTree(new K7FakeCopilot(K7Scripts.of(K7Scripts.NORMALIZATION)).apply(focus)).path("patch"))
        .as("NO_PATCH_FOCUS").isEmpty();
    K7Script invalid = K7Scripts.of(K7Scripts.OOP);
    assertThat(new K7FakeCopilot(invalid).apply(focus)).doesNotStartWith("{");
    assertThat(new K7FakeCopilot(invalid).apply(focus + "<error_validacion>\nx\n</error_validacion>")).startsWith("{");

    String cases = prompt("CASES", "{\"dimensions\":[{\"key\":\"a\"},{\"key\":\"b\"},{\"key\":\"c\"}],\"golden_cases\":[]}");
    JsonNode requested = json.readTree(new K7FakeCopilot(good).apply(cases)).path("patch").get(0);
    assertThat(requested.path("op").asText()).isEqualTo("request_cases");
    assertThat(requested.path("cases")).hasSize(4);
    assertThat(json.readTree(new K7FakeCopilot(K7Scripts.of(K7Scripts.CHALLENGE)).apply(cases)).path("patch"))
        .as("NO_REQUEST_CASES").isEmpty();
  }

  @Test
  void theScriptsHaveThreeDimensionsThatAddUpTo100AndAllFourJourneys() {
    assertThat(K7Scripts.ALL_IDS).hasSize(4);
    for (String id : List.of(K7Scripts.RECURSION, K7Scripts.NORMALIZATION, K7Scripts.OOP)) {
      K7Script script = K7Scripts.of(id);
      assertThat(script.dimensions().stream().mapToInt(K7Script.Dim::weight).sum()).isEqualTo(100);
      assertThat(script.material()).isNotEmpty();
    }
    assertThat(K7Scripts.of(K7Scripts.CHALLENGE).challenge()).isTrue();
    assertThat(K7Scripts.maxMessagesOfAny()).isEqualTo(9);
    assertThat(K7Settings.journeys("poo-java,recursion-python")).containsExactly("recursion-python", "poo-java");
  }

  private static String prompt(String stage, String draft) {
    return K7FakeCopilot.TASK + "\n<etapa>\n" + stage + "\n</etapa>\n<borrador>\nBundle parcial (JSON):\n" + draft
        + "\n\nEstado del borrador:\n</borrador>\n";
  }

  private static K7Result result(String id, String status) {
    return new K7Result(id, id, status, "", 3, List.of(1000L, 2000L, 3000L), 1, 0, 0, List.of("FOCUS: manual"), 4,
        List.of(new K7Result.CaseDetail(0, 2, false, 20, true)), "PASSED", "mae=3", true, Map.of("check", "OK"),
        Map.of("FOCUS", 3L), 55, 1, 94, 1000);
  }
}
