package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SummaryPlanTest {

  private static SummaryPlan.Section section(String id, String title) {
    return new SummaryPlan.Section(id, title, "", SummaryPlan.Depth.NORMAL, false, false);
  }

  @Test
  void clipsTextsDropsControlCharactersAndDefaultsTheCatalogs() {
    var plan = new SummaryPlan("  Micro\u0007servicios  ", "x".repeat(400), null,
        List.of(new SummaryPlan.Section(null, "A\nB", null, null, true, false)),
        List.of("uno", "uno", " ", "dos", "tres", "cuatro", "cinco", "seis"), null);

    assertThat(plan.title()).isEqualTo("Micro servicios");
    assertThat(plan.goal()).hasSize(SummaryPlan.MAX_TEXT_CHARS);
    assertThat(plan.level()).isEqualTo(SummaryPlan.Level.INTERMEDIATE);
    assertThat(plan.sections().get(0).title()).isEqualTo("A B");
    assertThat(plan.sections().get(0).depth()).isEqualTo(SummaryPlan.Depth.NORMAL);
    assertThat(plan.sections().get(0).focus()).isEmpty();
    assertThat(plan.emphasis()).containsExactly("uno", "dos", "tres", "cuatro", "cinco");
    assertThat(plan.exclude()).isEmpty();
  }

  @Test
  void rejectsAShortTitleNoSectionsOrTooManySections() {
    assertThatThrownBy(() -> new SummaryPlan("ab", "", null, List.of(section(null, "A")), List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SummaryPlan("Título", "", null, List.of(), List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    var eleven = java.util.stream.IntStream.range(0, 11).mapToObj(i -> section(null, "S" + i)).toList();
    assertThatThrownBy(() -> new SummaryPlan("Título", "", null, eleven, List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> section(null, " ")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void keepsTheIdsOfSectionsThatStayAndGivesNewOnesFreshIds() {
    var previous = new SummaryPlan("Título", "", null, List.of(section("s1", "Kafka"), section("s2", "Docker")),
        List.of(), List.of());
    var next = new SummaryPlan("Título", "", null,
        List.of(section(null, "kafka"), section("s2", "Docker renombrado"), section("inventado", "Seguridad"),
            section("s2", "Duplicado")), List.of(), List.of());

    var stable = next.withStableIds(Optional.of(previous));

    assertThat(stable.sections()).extracting(SummaryPlan.Section::id).containsExactly("s1", "s2", "s3", "s4");
  }

  @Test
  void numbersAPlanWithoutPreviousVersion() {
    var plan = new SummaryPlan("Título", "", null, List.of(section(null, "A"), section(null, "B")), List.of(),
        List.of()).withStableIds(Optional.empty());

    assertThat(plan.sections()).extracting(SummaryPlan.Section::id).containsExactly("s1", "s2");
    assertThat(plan.uncoveredCount()).isZero();
    assertThat(plan.sections().get(0).withUncovered(true).uncovered()).isTrue();
  }

  @Test
  void buildsAPlanFromTheSubheadingsWithoutTheTitle() {
    var plan = SummaryPlan.fromHeadings("## Microservicios\nIntro.\n### Qué es\ntexto\n### **Kafka**\nmás");

    assertThat(plan).isPresent();
    assertThat(plan.get().title()).isEqualTo("Microservicios");
    assertThat(plan.get().sections()).extracting(SummaryPlan.Section::title).containsExactly("Qué es", "Kafka");
    assertThat(SummaryPlan.fromHeadings("## Solo título\nsin secciones")).isEmpty();
    assertThat(SummaryPlan.fromHeadings(null)).isEmpty();
  }

  @Test
  void readsTheCatalogsIgnoringCase() {
    assertThat(SummaryPlan.Level.of(" Advanced ")).contains(SummaryPlan.Level.ADVANCED);
    assertThat(SummaryPlan.Level.of("otro")).isEmpty();
    assertThat(SummaryPlan.Level.of(null)).isEmpty();
    assertThat(SummaryPlan.Depth.of("DEEP")).contains(SummaryPlan.Depth.DEEP);
    assertThat(SummaryPlan.Depth.of("")).isEmpty();
    assertThat(SummaryPlan.Depth.DEEP.weight()).isEqualTo(3);
    assertThat(SummaryPlan.Depth.BRIEF.wire()).isEqualTo("brief");
    assertThat(SummaryPlan.Level.BASIC.wire()).isEqualTo("basic");
  }
}
