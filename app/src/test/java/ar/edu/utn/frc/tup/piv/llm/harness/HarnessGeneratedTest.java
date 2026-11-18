package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Case;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Generated;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Measured;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.SetOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Pruebas puras del modo {@code golden=generated}: pedido, bundle, cuentas, reporte y checkpoint. */
class HarnessGeneratedTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Map<String, Double> WEIGHTS = Map.of("a", 60.0, "b", 40.0);

  @TempDir
  Path dir;

  private static JsonNode transcript() {
    var turns = JSON.createArrayNode();
    turns.addObject().put("role", "STUDENT").put("content", "hola").put("position", 0);
    turns.addObject().put("role", "TUTOR").put("content", "contame").put("position", 1);
    return turns;
  }

  private static Case generatedCase(String level, int a, int b, Map<String, Integer> rehearsal) {
    return new Case(level, transcript(), Map.of("a", a, "b", b), Map.of("a", "evidencia"), rehearsal);
  }

  private static SetOutcome outcome(List<Case> cases, List<Map<String, Integer>> medians) {
    return new SetOutcome("course-normalizacion", WEIGHTS, cases, medians, "FAILED_VERDICT", "mae=12");
  }

  @Test
  void elPedidoLlevaLaRubricaConPesosYAnclasComoLaMandaElFront() {
    ObjectNode set = HarnessGoldenSets.load("course-normalizacion");

    ObjectNode body = HarnessGenerated.proposalBody(set);

    assertThat(body.get("count").asInt()).isEqualTo(5);
    assertThat(body.at("/challenge_context/statement").asText()).contains("Normalización");
    assertThat(body.get("dimensions")).hasSize(2);
    JsonNode first = body.get("dimensions").get(0);
    assertThat(first.get("key").asText()).isEqualTo("precision_conceptual");
    assertThat(first.get("weight").asInt()).isEqualTo(60);
    assertThat(first.at("/anchors/low/reference_score").asInt()).isEqualTo(25);
    assertThat(first.at("/anchors/high/behavior").asText()).isNotBlank();
    assertThat(HarnessGenerated.statementOf(HarnessGoldenSets.load("challenge-pila")))
        .isEqualTo("Implementá una pila con arreglo dinámico.");
  }

  @Test
  void elBundleConfirmaLosCasosTalCualConReferenciaIgualAlObjetivoYFuenteTarget() {
    ObjectNode set = HarnessGoldenSets.load("course-normalizacion");
    Map<String, Integer> target = Map.of("precision_conceptual", 25, "aplicacion", 80);
    var generated = new Generated("k", 1, "course-normalizacion", "p", 1, 12, 300,
        List.of(new Case("LOW", transcript(), target, Map.of("aplicacion", "porque sí"), Map.of())), "t");

    ObjectNode bundle = HarnessGenerated.bundle(set, generated, false);

    assertThat(bundle.get("golden_cases")).hasSize(1);
    JsonNode only = bundle.get("golden_cases").get(0);
    assertThat(only.at("/reference_scores/precision_conceptual").asInt()).isEqualTo(25);
    assertThat(only.at("/reference_scores/aplicacion").asInt()).isEqualTo(80);
    assertThat(only.at("/score_source/precision_conceptual").asText()).isEqualTo("TARGET");
    assertThat(only.at("/score_source/aplicacion").asText()).isEqualTo("TARGET");
    assertThat(only.at("/transcript/1/content").asText()).isEqualTo("contame");
    assertThat(only.get("level_hint").asText()).isEqualTo("LOW");
    assertThat(only.has("challenge_context")).isFalse();
    assertThat(bundle.has("skills")).isFalse();
    assertThat(set.get("golden_cases")).hasSize(5);

    ObjectNode challenge = HarnessGenerated.bundle(HarnessGoldenSets.load("challenge-pila"), generated, true);
    assertThat(challenge.get("golden_cases").get(0).get("challenge_context").asText()).contains("pila");
    assertThat(challenge.get("skills")).hasSize(1);
  }

  @Test
  void calculaSesgoMaeCasosSobreElLimiteYMaximoPorDimension() {
    // Caso 1: objetivo 20/30, evaluador 40/50: errores +20/+20, final +20 (sobre el límite).
    // Caso 2: objetivo 60/60, evaluador 58/64: errores -2/+4, final +0.4 (bajo el límite).
    var cases = List.of(generatedCase("LOW", 20, 30, Map.of("a", 30, "b", 30)),
        generatedCase("MEDIUM", 60, 60, Map.of()));
    var medians = List.of(Map.of("a", 40, "b", 50), Map.of("a", 58, "b", 64));

    var summary = HarnessGenerated.summarize(List.of(outcome(cases, medians)));

    assertThat(summary.sets()).isEqualTo(1);
    assertThat(summary.cases()).isEqualTo(2);
    assertThat(summary.points()).isEqualTo(4);
    assertThat(summary.meanBias()).isCloseTo((20 + 20 - 2 + 4) / 4.0, within(1e-9));
    assertThat(summary.mae()).isCloseTo((20 + 20 + 2 + 4) / 4.0, within(1e-9));
    assertThat(summary.casesOverLimit()).isEqualTo(1);
    assertThat(summary.maxErrorByDimension())
        .containsEntry("course-normalizacion/a", 20).containsEntry("course-normalizacion/b", 20);
    assertThat(summary.rehearsalCases()).isEqualTo(1);
    assertThat(summary.rehearsalBias()).isCloseTo((10 + 0) / 2.0, within(1e-9));
    assertThat(HarnessGenerated.finalError(WEIGHTS, Map.of("a", 60, "b", 60), Map.of("a", 58, "b", 64)))
        .isCloseTo(0.4, within(1e-9));
  }

  @Test
  void unSetSinMedianasCompletasNoEntraEnLasCifras() {
    var cases = List.of(generatedCase("LOW", 20, 30, Map.of()));

    var summary = HarnessGenerated.summarize(List.of(outcome(cases, List.of())));

    assertThat(summary.sets()).isZero();
    assertThat(summary.points()).isZero();
    assertThat(summary.meanBias()).isNaN();
    assertThat(summary.rehearsalBias()).isNaN();
  }

  @Test
  void elReporteMuestraVeredictoPorCasoYDimensionYLosTotales() {
    var cases = List.of(generatedCase("LOW", 20, 30, Map.of("a", 30, "b", 30)),
        generatedCase("MEDIUM", 60, 60, Map.of()));
    var medians = List.of(Map.of("a", 40, "b", 50), Map.of("a", 58, "b", 64));

    String report = HarnessGeneratedReport.render(
        List.of(outcome(cases, medians), outcome(cases, List.of())),
        new HarnessGeneratedReport.GenerationCalls(11, 22), 70, 9000, "rehearsal-repetitions=2, target-mode=EXACT");

    assertThat(report).contains("Configuración del generador: rehearsal-repetitions=2, target-mode=EXACT.");
    assertThat(report).contains("Llamadas de generación: 11. Llamadas de ensayo: 22. Llamadas de calibración: 70."
        + " Total: 103 de un tope de 9000.");
    assertThat(report).contains("Veredicto: FAILED_VERDICT (mae=12)");
    assertThat(report).contains("| 1 | LOW | a | 20 | 40 | +20.0 | 30 | +10.0 |");
    assertThat(report).contains("| 2 | MEDIUM | b | 60 | 64 | +4.0 | - | - |");
    assertThat(report).contains("Error final con signo por caso: +20.0, +0.4");
    assertThat(report).contains("Sin medianas completas");
    assertThat(report).contains("Sesgo medio con signo (evaluador − objetivo): +10.5 puntos");
    assertThat(report).contains("MAE contra el objetivo: 11.5 puntos");
    assertThat(report).contains("Casos sobre el error final de 10: 1 de 2");
    assertThat(report).contains("Sesgo medio del ensayo (ensayo − objetivo): +5.0 puntos, en 1 casos");
    assertThat(report).contains("MAE por caso: 20.0, 3.0.");
    assertThat(report).contains("- Sets aprobados (calibración PASSED): 0 de 2.");
    assertThat(report).contains("- Casos regenerados: 0 de 4.");
    assertThat(report).contains("course-normalizacion/a=11.0").contains("course-normalizacion/b=12.0");
  }

  @Test
  void elSesgoSeAbreEnRangosDeObjetivoYSeCuentanSetsAprobadosYCasosRegenerados() {
    // Objetivos: a=20 (< 40), b=30 (< 40); a=60 (40 a 70), b=60 (40 a 70); a=90 y b=80 (> 70).
    var low = new Case("LOW", transcript(), Map.of("a", 20, "b", 30), Map.of("a", "e"), Map.of(), 2);
    var middle = new Case("MEDIUM", transcript(), Map.of("a", 60, "b", 60), Map.of("a", "e"), Map.of(), 1);
    var high = new Case("HIGH", transcript(), Map.of("a", 90, "b", 80), Map.of("a", "e"), Map.of(), 3);
    var medians = List.of(Map.of("a", 30, "b", 40), Map.of("a", 58, "b", 62), Map.of("a", 85, "b", 82));
    var passed = new SetOutcome("course-normalizacion", WEIGHTS, List.of(low, middle, high), medians, "PASSED", "");
    var failed = new SetOutcome("course-normalizacion", WEIGHTS, List.of(low), List.of(), "FAILED_VERDICT", "");

    HarnessGenerated.Summary summary = HarnessGenerated.summarize(List.of(passed, failed));

    assertThat(summary.approvedSets()).isEqualTo(1);
    assertThat(summary.generatedCases()).isEqualTo(4);
    assertThat(summary.regeneratedCases()).isEqualTo(3);
    var ranges = summary.ranges();
    assertThat(ranges).extracting(HarnessGenerated.RangeStat::label).containsExactly("< 40", "40 a 70", "> 70");
    assertThat(ranges.get(0).points()).isEqualTo(2);
    assertThat(ranges.get(0).bias()).isCloseTo(10.0, within(0.001));
    assertThat(ranges.get(1).bias()).isCloseTo(0.0, within(0.001));
    assertThat(ranges.get(1).mae()).isCloseTo(2.0, within(0.001));
    assertThat(ranges.get(2).bias()).isCloseTo(-1.5, within(0.001));
    assertThat(ranges.get(2).mae()).isCloseTo(3.5, within(0.001));
    assertThat(summary.maeByDimension().get("course-normalizacion/a")).isCloseTo((10 + 2 + 5) / 3.0, within(0.001));
  }

  @Test
  void elRangoDelObjetivoUsaLosMismosCortesQueElReporteDeV5() {
    assertThat(HarnessGenerated.rangeOf(39)).isZero();
    assertThat(HarnessGenerated.rangeOf(40)).isEqualTo(1);
    assertThat(HarnessGenerated.rangeOf(70)).isEqualTo(1);
    assertThat(HarnessGenerated.rangeOf(71)).isEqualTo(2);
  }

  @Test
  void sinEnsayoNiDatosElReporteLoDice() {
    String report = HarnessGeneratedReport.render(List.of(),
        new HarnessGeneratedReport.GenerationCalls(0, 0), 0, 10, "rehearsal-repetitions=1, target-mode=EXACT");

    assertThat(report).contains("Sesgo medio con signo (evaluador − objetivo): sin datos puntos");
    assertThat(report).contains("Ensayo: no vino en las propuestas.");
    assertThat(report).contains("Error máximo por dimensión: sin datos.");
  }

  @Test
  void leeLosCasosDeLaRespuestaYElEnsayoDelResultadoGuardado() throws IOException {
    JsonNode response = JSON.readTree("""
        {"items":[{"transcript":[{"role":"STUDENT","content":"x","position":0}],
        "suggestion":{"target_level":"HIGH","reference_scores":{"a":80,"b":90},
        "score_justifications":{"a":"porque"}}}]}""");
    JsonNode stored = JSON.readTree("{\"cases\":[{\"rehearsalScores\":{\"a\":70,\"b\":95}}]}");

    List<Case> cases = HarnessGenerated.casesOf(response, stored);
    List<Case> snake = HarnessGenerated.casesOf(response,
        JSON.readTree("{\"cases\":[{\"rehearsal_scores\":{\"a\":71}}]}"));
    List<Case> withoutStored = HarnessGenerated.casesOf(response, null);

    assertThat(cases).hasSize(1);
    assertThat(cases.get(0).targetLevel()).isEqualTo("HIGH");
    assertThat(cases.get(0).target()).containsEntry("a", 80).containsEntry("b", 90);
    assertThat(cases.get(0).justifications()).containsEntry("a", "porque");
    assertThat(cases.get(0).rehearsal()).containsEntry("a", 70).containsEntry("b", 95);
    assertThat(snake.get(0).rehearsal()).containsEntry("a", 71);
    assertThat(withoutStored.get(0).rehearsal()).isEmpty();
    assertThat(withoutStored.get(0).attempts()).isEqualTo(1);
    List<Case> regenerated = HarnessGenerated.casesOf(response,
        JSON.readTree("{\"cases\":[{\"rehearsalScores\":{\"a\":70},\"generation\":{\"attempts\":3}}]}"));
    assertThat(regenerated.get(0).attempts()).isEqualTo(3);
    assertThat(regenerated.get(0).regenerated()).isTrue();
  }

  @Test
  void elProveedorFalsoReconoceLasDosPlantillasDelGenerador() {
    assertThat("TAREA: CASO_GOLDEN_SET_V5").startsWith(HarnessFakeProvider.GENERATOR_TASK);
    assertThat("TAREA: CASO_GOLDEN_SET_V6").startsWith(HarnessFakeProvider.GENERATOR_TASK);
  }

  @Test
  void elCheckpointRecuerdaLoGeneradoYLoMedidoAlReabrir() throws IOException {
    Path file = dir.resolve("cp.json");
    HarnessCheckpoint first = HarnessCheckpoint.load(file);
    var cases = List.of(generatedCase("LOW", 20, 30, Map.of("a", 25)));
    first.addGenerated(new Generated("g", 1, "s", "p1", 2, 30, 900, List.of(), "t0"));
    assertThat(first.generatedFor("g", 1)).isEmpty();
    var regenerated = List.of(new Case("LOW", transcript(), Map.of("a", 20, "b", 30), Map.of("a", "evidencia"),
        Map.of("a", 25), 3));
    first.addGenerated(new Generated("g", 1, "s", "p2", 1, 12, 400, regenerated, "t1", 5));
    first.addMeasured(new Measured("k", 1, "s", "PASSED", "mae=1", List.of(Map.of("a", 21)), "t2"));

    HarnessCheckpoint reopened = HarnessCheckpoint.load(file);

    assertThat(reopened.generatedFor("g", 1)).get().satisfies(g -> {
      assertThat(g.proposalId()).isEqualTo("p2");
      assertThat(g.cases().get(0).target()).containsEntry("b", 30);
      assertThat(g.cases().get(0).transcript().get(1).get("content").asText()).isEqualTo("contame");
      assertThat(g.cases().get(0).attempts()).isEqualTo(3);
      assertThat(g.cases().get(0).regenerated()).isTrue();
      assertThat(g.generatorCalls()).isEqualTo(5);
      assertThat(g.rehearsalCalls()).isEqualTo(7);
    });
    assertThat(reopened.generatedFor("g", 2)).isEmpty();
    assertThat(reopened.isMeasured("k", 1)).isTrue();
    assertThat(reopened.isMeasured("k", 2)).isFalse();
    assertThat(reopened.generated()).hasSize(2);
    assertThat(reopened.measured()).hasSize(1);
    assertThat(reopened.generationCalls()).isEqualTo(42);
    assertThat(reopened.totalCalls()).isEqualTo(42);
  }

  @Test
  void elProveedorFalsoPuntuaElObjetivoMasUnSesgoConTope() {
    assertThat(HarnessFakeProvider.biasedScore(20)).isEqualTo(20 + HarnessFakeProvider.GENERATED_BIAS);
    assertThat(HarnessFakeProvider.biasedScore(95)).isEqualTo(100);
  }

  @Test
  void generatedEsUnTipoDeGoldenYElDefaultSonSeisSets() {
    assertThat(HarnessSettings.GoldenKind.valueOf("GENERATED")).isNotNull();
    assertThat(HarnessSettings.DEFAULT_GENERATED_SETS).isEqualTo(6);
  }

  @Test
  void elPeorCasoDeUnSetSumaIntentosEnsayosCalibracionYMargenDe429() {
    var budget = new HarnessBudget(5, 2, 3, 5);

    assertThat(budget.generationWorstCase()).isEqualTo(60);
    assertThat(budget.calibrationWorstCase()).isEqualTo(25);
    assertThat(budget.setReserve()).isEqualTo(102);
    assertThat(budget.safeSets(400)).isEqualTo(3);
    assertThat(budget.describe()).contains("102").contains("3 intentos").contains("4").contains("20 %");
  }

  @Test
  void conMenosRegeneracionesOCalibracionEntranMasSets() {
    assertThat(new HarnessBudget(5, 1, 3, 5).setReserve()).isEqualTo(78);
    assertThat(new HarnessBudget(5, 1, 3, 5).safeSets(400)).isEqualTo(5);
    assertThat(new HarnessBudget(5, 1, 3, 3).setReserve()).isEqualTo(66);
    assertThat(new HarnessBudget(5, 1, 3, 3).safeSets(400)).isEqualTo(6);
    assertThat(new HarnessBudget(5, 0, 3, 5).safeSets(400)).isEqualTo(7);
  }

  @Test
  void unTopeJustoDebajoDelPeorCasoDeDosSetsNoAlcanzaParaElSegundoSiElPrimeroGastoAlgo() {
    var budget = new HarnessBudget(5, 2, 1, 5);
    long worstTwoSets = 2 * budget.setReserve();

    assertThat(HarnessBudget.fits(0, budget.setReserve(), worstTwoSets - 1)).isTrue();
    assertThat(HarnessBudget.fits(budget.setReserve() / 2 + 1, budget.setReserve(), budget.setReserve() + 5))
        .isFalse();
  }

  @Test
  void elReintentoPor429QueHariaPasarElTopeCorta() {
    var budget = new HarnessBudget(5, 2, 1, 5);
    long max = budget.setReserve() + 10;

    assertThat(HarnessBudget.fits(0, budget.setReserve(), max)).isTrue();
    assertThat(HarnessBudget.fits(11, budget.setReserve(), max)).isFalse();
    assertThat(HarnessBudget.fits(max, 0, max)).isFalse();
    assertThat(HarnessBudget.fits(max - 1, 1, max)).isTrue();
  }
}
