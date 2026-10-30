package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SupportPolicyTest {
  private static final UUID DOCUMENT = UUID.randomUUID();

  private static DocumentChunk chunk(String content, double score) {
    return DocumentChunk.nuevo(java.util.UUID.randomUUID(), DOCUMENT, "apunte.pdf", 1, 0, content).conSimilitud(score);
  }

  private static DocumentChunk chunk(String content, double score, String pageType) {
    return chunk(content, score).conClasificacion(pageType, null);
  }

  /** Consumo con switch exhaustivo sobre el tipo sellado, como lo hará el servicio. */
  private static String describe(SupportAssessment assessment) {
    return switch (assessment) {
      case SupportAssessment.Supported supported -> "responde con " + supported.evidence().size();
      case SupportAssessment.InsufficientSupport insufficient ->
          "se abstiene " + insufficient.supportingChunks() + "/" + insufficient.requiredChunks();
    };
  }

  @Test
  void supportsWhenEnoughChunksAreAboveTheThreshold() {
    var policy = new SupportPolicy(0.80, 5, 2);

    var assessment = policy.evaluate(List.of(chunk("a", 0.91), chunk("b", 0.85), chunk("c", 0.40)));

    assertThat(assessment).isInstanceOf(SupportAssessment.Supported.class);
    assertThat(((SupportAssessment.Supported) assessment).evidence())
        .extracting(DocumentChunk::contentText)
        .containsExactly("a", "b");
    assertThat(describe(assessment)).isEqualTo("responde con 2");
    assertThat(policy.supports(List.of(chunk("a", 0.91), chunk("b", 0.85)))).isTrue();
  }

  @Test
  void abstainsWhenEveryChunkIsBelowTheThreshold() {
    var policy = new SupportPolicy(0.80, 5, 1);

    var assessment = policy.evaluate(List.of(chunk("a", 0.79), chunk("b", 0.10)));

    assertThat(assessment).isEqualTo(new SupportAssessment.InsufficientSupport(0, 1));
    assertThat(assessment.supported()).isFalse();
    assertThat(describe(assessment)).isEqualTo("se abstiene 0/1");
  }

  @Test
  void aScoreExactlyOnTheThresholdCountsAsSupport() {
    var policy = new SupportPolicy(0.75, 3, 1);

    assertThat(policy.supports(List.of(chunk("borde", 0.75)))).isTrue();
    assertThat(policy.supports(List.of(chunk("apenas abajo", Math.nextDown(0.75))))).isFalse();
  }

  @Test
  void abstainsWhenFewerChunksThanTheMinimumPassTheThreshold() {
    var policy = new SupportPolicy(0.70, 5, 3);

    var assessment = policy.evaluate(List.of(chunk("a", 0.90), chunk("b", 0.88), chunk("c", 0.20)));

    assertThat(assessment).isEqualTo(new SupportAssessment.InsufficientSupport(2, 3));
  }

  @Test
  void anEmptyOrNullResultAlwaysAbstains() {
    var policy = new SupportPolicy(-1.0, 1, 1);

    assertThat(policy.evaluate(List.of())).isEqualTo(new SupportAssessment.InsufficientSupport(0, 1));
    assertThat(policy.evaluate(null)).isEqualTo(new SupportAssessment.InsufficientSupport(0, 1));
  }

  @Test
  void onlyTheTopKBestScoredChunksAreConsideredRegardlessOfInputOrder() {
    var policy = new SupportPolicy(0.50, 2, 2);
    List<DocumentChunk> unordered =
        List.of(chunk("bajo", 0.10), chunk("alto", 0.95), chunk("medio", 0.60), chunk("x", 0.55));

    var assessment = policy.evaluate(unordered);

    assertThat(((SupportAssessment.Supported) assessment).evidence())
        .extracting(DocumentChunk::contentText)
        .containsExactly("alto", "medio");
  }

  @Test
  void chunksBeyondTopKDoNotCountEvenIfTheyPassTheThreshold() {
    var policy = new SupportPolicy(0.50, 2, 2);

    var assessment = policy.evaluate(List.of(chunk("a", 0.90), chunk("b", 0.40), chunk("c", 0.30)));

    assertThat(assessment).isEqualTo(new SupportAssessment.InsufficientSupport(1, 2));
  }

  @Test
  void aNanScoreNeitherSupportsNorTakesATopKSlot() {
    var policy = new SupportPolicy(0.50, 1, 1);

    assertThat(policy.supports(List.of(chunk("nan", Double.NaN), chunk("real", 0.90)))).isTrue();
    assertThat(policy.supports(List.of(chunk("nan", Double.NaN)))).isFalse();
  }

  @Test
  void withinTheToleranceBandProseWinsOverATable() {
    var policy = new SupportPolicy(0.70, 5, 1);
    DocumentChunk table = chunk("tabla", 0.901, "TABLE");
    DocumentChunk prose = chunk("prosa", 0.899);

    var assessment = policy.evaluate(List.of(table, prose));

    assertThat(((SupportAssessment.Supported) assessment).evidence())
        .extracting(DocumentChunk::contentText)
        .startsWith("prosa");
  }

  @Test
  void aRealDifferenceInSimilarityIsNotReorderedByPageType() {
    var policy = new SupportPolicy(0.70, 5, 1);
    DocumentChunk table = chunk("tabla", 0.95, "TABLE");
    DocumentChunk prose = chunk("prosa", 0.90);

    var assessment = policy.evaluate(List.of(prose, table));

    assertThat(((SupportAssessment.Supported) assessment).evidence())
        .extracting(DocumentChunk::contentText)
        .startsWith("tabla");
  }

  @Test
  void theEvidenceCannotBeModifiedFromOutside() {
    List<DocumentChunk> mutable = new ArrayList<>(List.of(chunk("a", 0.9)));
    var supported = new SupportAssessment.Supported(mutable);
    mutable.clear();

    assertThat(supported.evidence()).hasSize(1);
    assertThat(supported.supported()).isTrue();
    assertThatThrownBy(() -> supported.evidence().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aNullChunkInsideTheResultIsRejected() {
    var policy = new SupportPolicy(0.5, 3, 1);

    assertThatThrownBy(() -> policy.evaluate(Arrays.asList(chunk("a", 0.9), null)))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest(name = "minScore={0}, topK={1}, minChunks={2}")
  @CsvSource({
    "NaN, 3, 1",
    "Infinity, 3, 1",
    "-1.0001, 3, 1",
    "1.0001, 3, 1",
    "0.5, 0, 1",
    "0.5, -2, 1",
    "0.5, 3, 0",
    "0.5, 3, 4"
  })
  void rejectsInvalidPolicies(double minScore, int topK, int minChunks) {
    assertThatThrownBy(() -> new SupportPolicy(minScore, topK, minChunks))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsTheBoundaryValuesOfAValidPolicy() {
    assertThat(new SupportPolicy(-1.0, 1, 1).minChunks()).isEqualTo(1);
    assertThat(new SupportPolicy(1.0, 4, 4).topK()).isEqualTo(4);
  }
}
