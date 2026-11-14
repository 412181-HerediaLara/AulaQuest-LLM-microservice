package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VisualChunkDeduplicatorTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID DOC = UUID.randomUUID();

  private final Map<UUID, String> titles = new HashMap<>();

  private DocumentChunk chunk(int page, String pageType, String title, String text) {
    UUID id = UUID.randomUUID();
    if (title != null) {
      titles.put(id, title);
    }
    return DocumentChunk.of(
        new DocumentChunk.Identity(id, COHORT, DOC),
        new DocumentChunk.Location("doc.pdf", page, 0),
        new DocumentChunk.Content(text, 0.0, pageType, null));
  }

  private VisualChunkDeduplicator.Candidate candidate(int page, String title, String content) {
    return new VisualChunkDeduplicator.Candidate(DOC, page, "diagram", title, content);
  }

  @Test
  void addsWhenNothingIndexedYet() {
    var decision = VisualChunkDeduplicator.decide(List.of(), titles, candidate(1, "Fig 1", "text"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.ADD);
    assertThat(decision.removeIds()).isEmpty();
    assertThat(decision.nearDuplicate()).isFalse();
  }

  @Test
  void dropsWhenFingerprintMatchesIgnoringCaseAndWhitespace() {
    DocumentChunk existing = chunk(1, "diagram", null, "Hello   World");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(9, null, "hello world"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.DROP);
  }

  @Test
  void dropsSameFigureWhenCandidateIsNotLonger() {
    DocumentChunk existing = chunk(2, "diagram", "Figure A", "a longer existing description");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(2, "figure a", "short text"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.DROP);
  }

  @Test
  void replacesSameFigureWhenCandidateIsLonger() {
    DocumentChunk existing = chunk(2, "diagram", "Figure A", "short");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(2, "Figure A", "a much more detailed description"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.ADD);
    assertThat(decision.removeIds()).containsExactly(existing.id());
  }

  @Test
  void blankTitleNeverMatchesByIdentity() {
    DocumentChunk existing = chunk(2, "diagram", " ", "short");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(2, " ", "totally different and longer content"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.ADD);
    assertThat(decision.removeIds()).isEmpty();
  }

  @Test
  void differentPageIsNotTheSameFigure() {
    DocumentChunk existing = chunk(2, "diagram", "Figure A", "short");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(3, "Figure A", "other and longer content here"));

    assertThat(decision.removeIds()).isEmpty();
  }

  @Test
  void reportsNearDuplicateWithoutDropping() {
    String base = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen "
        + "fifteen sixteen seventeen eighteen nineteen twenty";
    DocumentChunk existing = chunk(1, "diagram", null, base);

    // 20 shared words, 21 in the union: 20/21 ~= 0.952 > 0.95
    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(5, null, base + " extra"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.ADD);
    assertThat(decision.nearDuplicate()).isTrue();
  }

  @Test
  void dissimilarContentIsNotNearDuplicate() {
    DocumentChunk existing = chunk(1, "diagram", null, "alpha beta gamma");

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(5, null, "delta epsilon zeta"));

    assertThat(decision.nearDuplicate()).isFalse();
  }

  @Test
  void nullContentChunksAreTolerated() {
    DocumentChunk existing = chunk(1, "diagram", null, null);

    var decision = VisualChunkDeduplicator.decide(
        List.of(existing), titles, candidate(5, null, "something"));

    assertThat(decision.outcome()).isEqualTo(VisualChunkDeduplicator.Outcome.ADD);
  }

  @Test
  void fingerprintIsStableAndNormalized() {
    assertThat(VisualChunkDeduplicator.fingerprint("A  b\n c"))
        .isEqualTo(VisualChunkDeduplicator.fingerprint("  a b c "))
        .hasSize(64);
    assertThat(VisualChunkDeduplicator.fingerprint(null))
        .isEqualTo(VisualChunkDeduplicator.fingerprint(""));
  }
}
