package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pruebas puras de los sets de golden del arnés (WS-J). */
class HarnessGoldenSetsTest {

  @Test
  void hayCuatroSetsDosDeCursoYDosDeDesafioConDeCincoAOchoCasos() {
    assertThat(HarnessSettings.ALL_SETS).hasSize(4);
    long courses = HarnessSettings.ALL_SETS.stream()
        .filter(name -> "COURSE".equals(HarnessGoldenSets.load(name).get("kind").asText())).count();
    assertThat(courses).isEqualTo(2);
    for (String name : HarnessSettings.ALL_SETS) {
      ObjectNode set = HarnessGoldenSets.load(name);
      assertThat(set.get("golden_cases").size()).as(name).isBetween(5, 8);
      assertThat(HarnessGoldenSets.snippets(set)).as(name).doesNotHaveDuplicates();
    }
  }

  @Test
  void todosLosSetsTraenLosTresNivelesCompletosEnCadaDimension() {
    for (String name : HarnessSettings.ALL_SETS) {
      assertThat(HarnessGoldenSets.hasAllAnchors(HarnessGoldenSets.load(name))).as(name).isTrue();
    }
  }

  @Test
  void laVarianteConSkillsAdjuntaUnaSkillRealistaYSinSkillsNoAdjuntaNinguna() {
    ObjectNode base = HarnessGoldenSets.load("course-recursion");

    ObjectNode with = HarnessGoldenSets.bundle(base, true, null);
    ObjectNode without = HarnessGoldenSets.bundle(base, false, null);

    assertThat(with.get("skills")).hasSize(1);
    String markdown = with.get("skills").get(0).get("markdown").asText();
    assertThat(markdown.length()).isBetween(1500, 3000);
    assertThat(markdown).contains(HarnessFakeProvider.SKILL_TOKEN);
    assertThat(without.has("skills")).isFalse();
    assertThat(HarnessGoldenSets.hasAllAnchors(with)).isTrue();
    assertThat(HarnessGoldenSets.hasAllAnchors(without)).isTrue();
  }

  @Test
  void lasReferenciasDeRuidoSonLaMedianaDeLasCorridasYQuedanComoModelAccepted() {
    ObjectNode base = HarnessGoldenSets.load("challenge-pila");
    int cases = base.get("golden_cases").size();
    List<Map<String, Integer>> run1 = filled(cases, 50);
    List<Map<String, Integer>> run2 = filled(cases, 70);
    List<Map<String, Integer>> run3 = filled(cases, 60);

    ObjectNode bundle = HarnessGoldenSets.bundle(base, false,
        HarnessGoldenSets.byCase(List.of(run1, run2, run3), cases));

    var first = bundle.get("golden_cases").get(0);
    assertThat(first.get("reference_scores").get("invariantes").asInt()).isEqualTo(60);
    assertThat(first.get("score_source").get("crecimiento").asText()).isEqualTo("MODEL_ACCEPTED");
    assertThat(base.get("golden_cases").get(0).get("score_source").get("invariantes").asText())
        .isNotEqualTo("MODEL_ACCEPTED");
  }

  private static List<Map<String, Integer>> filled(int cases, int score) {
    return java.util.stream.IntStream.range(0, cases)
        .mapToObj(i -> Map.of("invariantes", score, "crecimiento", score, "casos_borde", score))
        .toList();
  }
}
