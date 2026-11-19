package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessTeamEvidence.CaseDecision;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessTeamEvidence.CaseStatus;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Propiedades, evidencia por caso, cifras y reporte del equipo del arnés: sin base ni proveedor. */
class HarnessTeamSupportTest {

  private static final List<String> TEAM_PROPERTIES =
      List.of("harness.team", "harness.modelB", "harness.modelArbiter", "harness.fake.teamDisagree",
          "harness.fake.teamDoubt");

  @TempDir
  Path dir;

  @AfterEach
  void limpiarPropiedades() {
    TEAM_PROPERTIES.forEach(System::clearProperty);
  }

  @Test
  void sinHarnessTeamLaTandaEsDeASolo() {
    HarnessSettings.Team team = HarnessSettings.parseTeam(Provider.REAL, "deepseek-v4.1-flash");

    assertThat(team.enabled()).isFalse();
  }

  @Test
  void conEquipoRealUsaLosModelosDelStackPorDefecto() {
    System.setProperty("harness.team", "si");

    HarnessSettings.Team team = HarnessSettings.parseTeam(Provider.REAL, "deepseek-v4.1-flash");

    assertThat(team.enabled()).isTrue();
    assertThat(team.modelB()).isEqualTo("gpt-6-luna");
    assertThat(team.modelArbiter()).isEqualTo("qwen3.8-flash");
  }

  @Test
  void conEquipoFalsoUsaNombresPropiosYElGuionPorDefecto() {
    System.setProperty("harness.team", "si");
    System.setProperty("harness.fake.teamDisagree", "40");

    HarnessSettings.Team team = HarnessSettings.parseTeam(Provider.FAKE, "harness-fake-evaluator");

    assertThat(team.modelB()).isEqualTo("harness-fake-evaluator-b");
    assertThat(team.modelArbiter()).isEqualTo("harness-fake-arbiter");
    assertThat(team.disagreePercent()).isEqualTo(40);
    assertThat(team.doubtPercent()).isEqualTo(HarnessSettings.Team.DEFAULT_DOUBT);
  }

  @Test
  void losTresModelosTienenQueSerDistintosPorqueLasLlamadasSeCuentanPorModelo() {
    System.setProperty("harness.team", "si");
    System.setProperty("harness.modelB", "deepseek-v4.1-flash");

    assertThatThrownBy(() -> HarnessSettings.parseTeam(Provider.REAL, "deepseek-v4.1-flash"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("tres modelos distintos");
  }

  @Test
  void harnessTeamConUnValorRaroFallaConMensajeClaro() {
    System.setProperty("harness.team", "tal vez");

    assertThatThrownBy(() -> HarnessSettings.parseTeam(Provider.FAKE, "m"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("harness.team");
  }

  @Test
  void laEtiquetaDelModeloSumaAlEquipoYSinEquipoEsElModeloDeSiempre() {
    HarnessSettings.Team on = new HarnessSettings.Team(true, "luna", "qwen", 20, 25);
    HarnessSettings withTeam = settings("deepseek", on);
    HarnessSettings alone = settings("deepseek", HarnessSettings.Team.off());

    assertThat(withTeam.modelLabel()).isEqualTo("deepseek+luna+qwen");
    assertThat(withTeam.models()).containsExactly("deepseek", "luna", "qwen");
    assertThat(alone.modelLabel()).isEqualTo("deepseek");
    assertThat(alone.models()).containsExactly("deepseek");
  }

  @Test
  void lasCifrasDeUnaCorridaSalenDeLaEvidenciaPorCaso() {
    List<CaseDecision> decisions = List.of(
        HarnessTeamEvidence.parse(1, evidence("AGREED")),
        HarnessTeamEvidence.parse(2, evidence("AGREED", "ARBITER_A")),
        HarnessTeamEvidence.parse(3, evidence("ARBITER_B", "DOUBT")),
        HarnessTeamEvidence.parse(4, null));

    HarnessTeamStats stats = HarnessTeamStats.of(decisions, 10, 4, 2, "ACERCA");

    assertThat(decisions).extracting(CaseDecision::status)
        .containsExactly(CaseStatus.AGREEMENT, CaseStatus.CHOSEN, CaseStatus.DOUBT, CaseStatus.SOLO_A);
    assertThat(stats.cases()).isEqualTo(4);
    assertThat(stats.agreed()).isEqualTo(1);
    assertThat(stats.chosen()).isEqualTo(1);
    assertThat(stats.doubt()).isEqualTo(1);
    assertThat(stats.soloA()).isEqualTo(1);
    assertThat(stats.callsPerCaseA()).isEqualTo(2.5);
    assertThat(stats.callsPerCaseB()).isEqualTo(1.0);
    assertThat(stats.callsPerCaseArbiter()).isEqualTo(0.5);
    assertThat(stats.totalCalls()).isEqualTo(16);
  }

  @Test
  void laLecturaDeLaDimensionConservaLoQueDijoCadaMiembro() {
    CaseDecision decision = HarnessTeamEvidence.parse(7, evidence("ARBITER_B"));

    HarnessTeamEvidence.Dimension dimension = decision.dimensions().get(0);
    assertThat(decision.caseOrder()).isEqualTo(7);
    assertThat(dimension.a().level()).isEqualTo("low");
    assertThat(dimension.b().score()).isEqualTo(58);
    assertThat(dimension.arbiter().decision()).isEqualTo("CHOSEN");
    assertThat(dimension.arbiter().side()).isEqualTo("B");
    assertThat(dimension.arbiter().rule()).isEqualTo("rubrica");
  }

  @Test
  void unaEvidenciaIlegibleCuentaComoSoloA() {
    assertThat(HarnessTeamEvidence.parse(1, "{no es json").status()).isEqualTo(CaseStatus.SOLO_A);
  }

  @Test
  void elReporteMuestraPorCorridaAcuerdoArbitroDudaLlamadasEfectoYDuracion() {
    var first = new HarnessTeamStats(10, 6, 3, 1, 0, 25, 10, 4, "ACERCA");
    var second = new HarnessTeamStats(10, 8, 1, 1, 0, 24, 10, 2, null);
    var rows = List.of(
        new HarnessTeamReport.Row("skills=no", 1, "course-recursion", 12_300, first),
        new HarnessTeamReport.Row("skills=no", 2, "challenge-pila", 9_700, second));

    String report = HarnessTeamReport.render("A = deepseek · B = luna", rows);

    assertThat(report).contains("## Equipo de evaluación", "A = deepseek · B = luna", "### Variante skills=no");
    assertThat(report).contains("| 1 | course-recursion | 10 | 6 | 3 | 1 | 0 | 2.5 | 1.0 | 0.4 | ACERCA | 12.3 s |");
    assertThat(report).contains("| 2 | challenge-pila | 10 | 8 | 1 | 1 | 0 | 2.4 | 1.0 | 0.2 | — | 9.7 s |");
    assertThat(report).contains("| **Total** |  | 20 | 14 | 4 | 2 | 0 | 2.5 | 1.0 | 0.3 | {ACERCA=1} | 22.0 s |");
    assertThat(report).contains("Sobre 20 casos: acuerdo A–B 70.0 %, resueltos por el árbitro 20.0 %, en duda 10.0 %");
  }

  @Test
  void sinCorridasConEquipoElReporteNoAgregaNada() {
    assertThat(HarnessTeamReport.render("modelos", List.of())).isEmpty();
  }

  @Test
  void elCheckpointGuardaLasCifrasDelEquipoYLasCorridasViejasNoLasTienen() throws IOException {
    Path file = dir.resolve("team.json");
    HarnessCheckpoint first = HarnessCheckpoint.load(file);
    var stats = new HarnessTeamStats(5, 3, 1, 1, 0, 12, 5, 2, "SIN_EFECTO");
    first.add(new HarnessCheckpoint.RunRecord("k", 1, "PASSED", null, 5, 19, 0, "stop", "", false,
        "2026-11-18T00:00:00Z", "set", "", stats));
    first.add(new HarnessCheckpoint.RunRecord("k", 2, "PASSED", null, 5, 4, 0, "stop", "", false,
        "2026-11-18T00:00:00Z", "set", ""));

    HarnessCheckpoint reopened = HarnessCheckpoint.load(file);

    assertThat(reopened.runs().get(0).team()).isEqualTo(stats);
    assertThat(reopened.runs().get(1).team()).isNull();
    assertThat(reopened.totalCalls()).isEqualTo(23);
  }

  private HarnessSettings settings(String model, HarnessSettings.Team team) {
    return new HarnessSettings(model, List.of(), 1, 100, Provider.FAKE, HarnessSettings.GoldenKind.NOISE,
        dir.resolve("c.json"), List.of(), 3, dir, 1L, new HarnessSettings.FakeBehavior(3, 0, 0, 0), 6, 40,
        HarnessSettings.GeneratorOptions.defaults(), team);
  }

  /** Evidencia con una dimensión por resolución; A lee bajo y B medio, como en un desacuerdo. */
  private static String evidence(String... resolutions) {
    StringBuilder outcomes = new StringBuilder();
    for (int i = 0; i < resolutions.length; i++) {
      String resolution = resolutions[i];
      boolean agreed = "AGREED".equals(resolution);
      String arbiter = agreed ? "null" : "DOUBT".equals(resolution)
          ? "{\"decision\":\"DOUBT\",\"reason\":\"sin regla\"}"
          : "{\"decision\":\"CHOSEN\",\"side\":\"" + resolution.substring(resolution.length() - 1)
              + "\",\"rule\":\"rubrica\"}";
      outcomes.append(i == 0 ? "" : ",").append("{\"dimension\":\"d").append(i).append("\",\"resolution\":\"")
          .append(resolution).append("\",\"level\":\"low\",\"score\":20,\"a\":{\"level\":\"low\",\"score\":20,"
              + "\"turn\":0,\"citation\":\"x\"},\"b\":{\"level\":\"").append(agreed ? "low" : "medium")
          .append("\",\"score\":").append(agreed ? 22 : 58).append(",\"turn\":0,\"citation\":\"y\"},\"arbiter\":")
          .append(arbiter).append(",\"referenceLevel\":\"low\"}");
    }
    return "{\"outcomes\":[" + outcomes + "]}";
  }
}
