package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SDD 23: cada fuente elegida con material sobre el umbral llega al modelo. */
class SourceBalancedSelectionTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OBSERVABILITY = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID THIRD = UUID.randomUUID();
  private static final SupportPolicy POLICY = new SupportPolicy(0.8, 8, 2);
  private static final SourceBalancedSelection.Limits LIMITS = new SourceBalancedSelection.Limits(2, 16);

  private static DocumentChunk chunk(UUID source, double score) {
    return DocumentChunk.nuevo(COURSE, source, source + ".pdf", 1, 0, "texto").conSimilitud(score);
  }

  // Lo que pasó en el incidente: una fuente se lleva todo el top-K global.
  private static List<DocumentChunk> dominated() {
    List<DocumentChunk> reranked = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      reranked.add(chunk(OBSERVABILITY, 0.90 - i * 0.001));
    }
    reranked.add(chunk(DEPLOYMENT, 0.84));
    reranked.add(chunk(DEPLOYMENT, 0.83));
    reranked.add(chunk(DEPLOYMENT, 0.82));
    return reranked;
  }

  @Test
  void aSourceThatWouldBeLeftOutGetsItsFloor() {
    var selection = SourceBalancedSelection.select(dominated(), POLICY, LIMITS);

    assertThat(selection.budget()).isEqualTo(8);
    assertThat(selection.chunks()).hasSize(8);
    assertThat(selection.chunks()).filteredOn(c -> c.documentId().equals(DEPLOYMENT)).hasSize(2);
    assertThat(selection.chunks()).filteredOn(c -> c.documentId().equals(OBSERVABILITY)).hasSize(6);
  }

  // El incidente: de Despliegue solo entraban una tabla y figuras.
  @Test
  void theFloorOfASourceTakesItsProseBeforeItsTablesAndFigures() {
    List<DocumentChunk> reranked = new ArrayList<>(dominated().subList(0, 10));
    DocumentChunk table = chunk(DEPLOYMENT, 0.86).conClasificacion("TABLE", null);
    DocumentChunk diagram = chunk(DEPLOYMENT, 0.85).conClasificacion("DIAGRAM", null);
    DocumentChunk prose = chunk(DEPLOYMENT, 0.83);
    reranked.add(2, table);
    reranked.add(3, diagram);
    reranked.add(prose);

    var selection = SourceBalancedSelection.select(reranked, new SupportPolicy(0.8, 4, 2), LIMITS);

    assertThat(selection.chunks()).contains(prose, table).doesNotContain(diagram);
  }

  @Test
  void theChosenKeepTheRerankedOrder() {
    List<DocumentChunk> reranked = dominated();

    var selection = SourceBalancedSelection.select(reranked, POLICY, LIMITS);

    assertThat(selection.chunks()).isSortedAccordingTo(
        (a, b) -> Integer.compare(reranked.indexOf(a), reranked.indexOf(b)));
  }

  @Test
  void withASingleSourceItIsTheSameAsCuttingTheTopK() {
    List<DocumentChunk> reranked = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      reranked.add(chunk(OBSERVABILITY, 0.95 - i * 0.01));
    }

    var selection = SourceBalancedSelection.select(reranked, POLICY, LIMITS);

    List<DocumentChunk> legacy = reranked.stream()
        .filter(c -> c.similarityScore() >= POLICY.minScore()).limit(POLICY.topK()).toList();
    assertThat(selection.chunks()).containsExactlyElementsOf(legacy);
    assertThat(selection.budget()).isEqualTo(POLICY.topK());
  }

  // AC3 con la fuente mixta: la prosa que quedó fuera del top-K viejo pero
  // sigue sobre el umbral no entra por el cupo y no desplaza a una tabla mejor
  // rankeada. Es el dato del incidente (prosa de Despliegue en el puesto 24).
  @Test
  void withASingleMixedSourceTheProseBelowTheTopKDoesNotDisplaceTheLegacyCut() {
    List<DocumentChunk> reranked = new ArrayList<>();
    for (int i = 0; i < POLICY.topK(); i++) {
      reranked.add(chunk(DEPLOYMENT, 0.95 - i * 0.01).conClasificacion("TABLE", null));
    }
    DocumentChunk proseOverTheThreshold = chunk(DEPLOYMENT, 0.81);
    reranked.add(proseOverTheThreshold);

    var selection = SourceBalancedSelection.select(reranked, POLICY, LIMITS);

    assertThat(selection.budget()).isEqualTo(POLICY.topK());
    assertThat(selection.chunks()).containsExactlyElementsOf(reranked.subList(0, POLICY.topK()));
    assertThat(selection.chunks()).doesNotContain(proseOverTheThreshold);
  }

  @Test
  void aSourceBelowTheThresholdGetsNoQuota() {
    List<DocumentChunk> reranked = new ArrayList<>(dominated().subList(0, 10));
    reranked.add(chunk(DEPLOYMENT, 0.79));

    var selection = SourceBalancedSelection.select(reranked, POLICY, LIMITS);

    assertThat(selection.chunks()).extracting(DocumentChunk::documentId).containsOnly(OBSERVABILITY);
    assertThat(selection.chunks()).allMatch(c -> c.similarityScore() >= POLICY.minScore());
  }

  @Test
  void manySourcesGrowTheBudgetUpToTheCap() {
    List<DocumentChunk> reranked = new ArrayList<>();
    for (int s = 0; s < 10; s++) {
      UUID source = UUID.randomUUID();
      reranked.add(chunk(source, 0.9));
      reranked.add(chunk(source, 0.85));
    }

    var selection = SourceBalancedSelection.select(reranked, POLICY, LIMITS);

    assertThat(selection.budget()).isEqualTo(16);
    assertThat(selection.chunks()).hasSize(16);
    // La primera vuelta del cupo llega a todas las fuentes antes que la segunda.
    assertThat(selection.chunks().stream().map(DocumentChunk::documentId).distinct().count())
        .isEqualTo(10);
  }

  @Test
  void threeSourcesWithAFloorOfTwoUseMoreThanTopK() {
    List<DocumentChunk> reranked = new ArrayList<>(dominated());
    reranked.add(chunk(THIRD, 0.81));
    reranked.add(chunk(THIRD, 0.805));
    SupportPolicy small = new SupportPolicy(0.8, 4, 2);

    var selection = SourceBalancedSelection.select(reranked, small, LIMITS);

    assertThat(selection.budget()).isEqualTo(6);
    assertThat(selection.chunks()).extracting(DocumentChunk::documentId)
        .containsOnly(OBSERVABILITY, DEPLOYMENT, THIRD).hasSize(6);
  }

  @Test
  void theCapNeverCutsATopKTheAdminSetHigher() {
    SupportPolicy wide = new SupportPolicy(0.8, 20, 2);

    var selection = SourceBalancedSelection.select(dominated(), wide, new SourceBalancedSelection.Limits(2, 4));

    assertThat(selection.budget()).isEqualTo(20);
    assertThat(selection.chunks()).hasSize(13);
  }

  @Test
  void withoutAFloorItIsTheLegacyCut() {
    var selection = SourceBalancedSelection.select(dominated(), POLICY, new SourceBalancedSelection.Limits(0, 16));

    assertThat(selection.chunks()).extracting(DocumentChunk::documentId).containsOnly(OBSERVABILITY);
  }

  @Test
  void nothingToChooseFrom() {
    assertThat(SourceBalancedSelection.select(null, POLICY, LIMITS).chunks()).isEmpty();
    assertThat(SourceBalancedSelection.select(List.of(), POLICY, LIMITS).chunks()).isEmpty();
  }

  @Test
  void theBudgetBecomesTheTopKOfThePolicyThatJudgesTheSupport() {
    var selection = SourceBalancedSelection.select(dominated(), new SupportPolicy(0.8, 4, 2),
        new SourceBalancedSelection.Limits(3, 16));

    SupportPolicy judged = selection.policyFor(POLICY);

    assertThat(judged.topK()).isEqualTo(6);
    assertThat(judged.minScore()).isEqualTo(POLICY.minScore());
    assertThat(judged.minChunks()).isEqualTo(POLICY.minChunks());
    assertThat(judged.evaluate(selection.chunks()).supported()).isTrue();
  }

  @Test
  void nearbyAlternateTheSources() {
    DocumentChunk a1 = chunk(OBSERVABILITY, 0.79);
    DocumentChunk a2 = chunk(OBSERVABILITY, 0.78);
    DocumentChunk a3 = chunk(OBSERVABILITY, 0.77);
    DocumentChunk b1 = chunk(DEPLOYMENT, 0.70);
    DocumentChunk b2 = chunk(DEPLOYMENT, 0.60);

    var interleaved = SourceBalancedSelection.interleaveBySource(List.of(b2, a3, a1, b1, a2));

    assertThat(interleaved).containsExactly(a1, b1, a2, b2, a3);
  }

  @Test
  void limitsRejectNonsense() {
    assertThatThrownBy(() -> new SourceBalancedSelection.Limits(-1, 16))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SourceBalancedSelection.Limits(2, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
