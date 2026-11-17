package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ExcerptBlocksTest {

  private static final String LONG_SENTENCE =
      "This is a complete sentence that has clearly more than eight words in it.";

  @Test
  void withoutSourceHeaderStripsLeadingHeaderLines() {
    String content = "[Fuente: manual.pdf p.3]\nFirst real line\nSecond line";

    assertThat(ExcerptBlocks.withoutSourceHeader(content)).isEqualTo("First real line\nSecond line");
  }

  @Test
  void withoutSourceHeaderReturnsSameInstanceWhenNoHeader() {
    String content = "No header here\n[Fuente: not at the start]";

    assertThat(ExcerptBlocks.withoutSourceHeader(content)).isSameAs(content);
  }

  @Test
  void withoutSourceHeaderHandlesWindowsLineEndings() {
    assertThat(ExcerptBlocks.withoutSourceHeader("[Fuente: a]\r\nbody")).isEqualTo("body");
  }

  @Test
  void classifyDetectsProseTableAndDiagramBlocks() {
    String content = LONG_SENTENCE + "\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n```\ncode\n```\n\nflowchart mermaid x";

    List<ExcerptBlocks.Block> blocks = ExcerptBlocks.classify(content);

    assertThat(blocks).extracting(ExcerptBlocks.Block::kind).containsExactly(
        ExcerptBlocks.Kind.PROSE, ExcerptBlocks.Kind.TABLE,
        ExcerptBlocks.Kind.DIAGRAM, ExcerptBlocks.Kind.DIAGRAM);
  }

  @Test
  void classifyIgnoresBlankBlocksAndTrimsContent() {
    List<ExcerptBlocks.Block> blocks = ExcerptBlocks.classify("  alpha  \n\n   \n\n beta ");

    assertThat(blocks).extracting(ExcerptBlocks.Block::raw).containsExactly("alpha", "beta");
  }

  @Test
  void tableRatioIsZeroForEmptyOrWhitespaceOnly() {
    assertThat(ExcerptBlocks.tableRatio("")).isZero();
    assertThat(ExcerptBlocks.tableRatio("   \n ")).isZero();
  }

  @Test
  void tableRatioCountsOnlyNonAlphanumericNonWhitespace() {
    // 2 symbols vs 2 letters -> 0.5
    assertThat(ExcerptBlocks.tableRatio("a|b|")).isEqualTo(0.5);
  }

  @Test
  void wordsLowercasesSplitsOnPunctuationAndHandlesNull() {
    assertThat(ExcerptBlocks.words("Hello, World! 42x")).containsExactly("hello", "world", "42x");
    assertThat(ExcerptBlocks.words(null)).isEmpty();
    assertThat(ExcerptBlocks.words("   ")).isEmpty();
  }

  @Test
  void bestProseSkipsBlocksWithoutFullSentences() {
    List<ExcerptBlocks.Block> blocks = List.of(
        new ExcerptBlocks.Block("too short", ExcerptBlocks.Kind.PROSE),
        new ExcerptBlocks.Block("| x | y |", ExcerptBlocks.Kind.TABLE));

    assertThat(ExcerptBlocks.bestProse(blocks, List.of())).isNull();
  }

  @Test
  void bestProsePrefersFirstBlockOnTieViaPositionBonus() {
    ExcerptBlocks.Block first = new ExcerptBlocks.Block(LONG_SENTENCE, ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block second = new ExcerptBlocks.Block(LONG_SENTENCE + " ", ExcerptBlocks.Kind.PROSE);

    assertThat(ExcerptBlocks.bestProse(List.of(first, second), List.of())).isSameAs(first);
  }

  @Test
  void bestProseQueryDensityCanOutweighPositionBonus() {
    ExcerptBlocks.Block first = new ExcerptBlocks.Block(LONG_SENTENCE, ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block second = new ExcerptBlocks.Block(
        "Photosynthesis converts light energy into chemical energy inside plants.",
        ExcerptBlocks.Kind.PROSE);

    // Query matches 4/4 words of the second block: 1 + 0.25 + 1 beats 1 + 0.5 + 0.
    assertThat(ExcerptBlocks.bestProse(List.of(first, second),
        List.of("photosynthesis", "light", "chemical", "plants"))).isSameAs(second);
  }

  @Test
  void firstTableReturnsFirstMatchOrNull() {
    ExcerptBlocks.Block prose = new ExcerptBlocks.Block("p", ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block table = new ExcerptBlocks.Block("|a|", ExcerptBlocks.Kind.TABLE);

    assertThat(ExcerptBlocks.firstTable(List.of(prose, table))).isSameAs(table);
    assertThat(ExcerptBlocks.firstTable(List.of(prose))).isNull();
  }

  @Test
  void fitGrowsWithNeighbouringProseWithinBudget() {
    ExcerptBlocks.Block before = new ExcerptBlocks.Block("Before.", ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block winner = new ExcerptBlocks.Block("Winner.", ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block after = new ExcerptBlocks.Block("After.", ExcerptBlocks.Kind.PROSE);

    String excerpt = ExcerptBlocks.fit(winner, List.of(before, winner, after), 200);

    assertThat(excerpt).isEqualTo("Before.\n\nWinner.\n\nAfter.");
  }

  @Test
  void fitDoesNotGrowOverTablesOrBeyondMaxChars() {
    ExcerptBlocks.Block winner = new ExcerptBlocks.Block("Winner.", ExcerptBlocks.Kind.PROSE);
    ExcerptBlocks.Block table = new ExcerptBlocks.Block("|a|b|", ExcerptBlocks.Kind.TABLE);
    ExcerptBlocks.Block bigProse = new ExcerptBlocks.Block("X".repeat(100), ExcerptBlocks.Kind.PROSE);

    String excerpt = ExcerptBlocks.fit(winner, List.of(winner, table, bigProse), 20);

    assertThat(excerpt).isEqualTo("Winner.");
  }
}
