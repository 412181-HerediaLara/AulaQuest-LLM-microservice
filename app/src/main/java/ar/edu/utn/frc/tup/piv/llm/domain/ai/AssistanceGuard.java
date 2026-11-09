package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Output filter that depends on the assistance level. It wraps {@link OutputAntiLeakGuard}:
 * the expected solution is checked at every level, and what the level does not allow is
 * left to the base guard. Without allowed blocks it behaves exactly like the base guard. */
@SuppressWarnings({"PMD.AvoidFieldNameMatchingMethodName", "PMD.CommentSize"})
public final class AssistanceGuard {
  /** Default cap on the lines of one code block returned in ASSISTED and AGENT. */
  public static final int DEFAULT_MAX_BLOCK_LINES = 30;
  /** Languages tag that marks pseudocode in the N2 ladder. */
  private static final Set<String> PSEUDOCODE_TAGS = Set.of("pseudocode", "pseudo", "pseudocodigo");
  /** Risk level used for the levels that allow code, where it no longer widens anything. */
  private static final String NEUTRAL_RISK = "medium";
  /** Placeholder prefix of masked blocks; it never looks like code. */
  private static final String MASK = "\u00a7\u00a7BLOCK";

  /** Base guard for everything a level does not allow. */
  private final OutputAntiLeakGuard base = new OutputAntiLeakGuard();
  /** Cap on the lines of one allowed block. */
  private final int maxBlockLines;

  /** Guard with the default block cap. */
  public AssistanceGuard() {
    this(DEFAULT_MAX_BLOCK_LINES);
  }

  /** @param maxBlockLinesParam cap on the lines of one allowed code block */
  public AssistanceGuard(int maxBlockLinesParam) {
    this.maxBlockLines = maxBlockLinesParam;
  }

  /** What is being reviewed.
   * @param assistance level of the request
   * @param hintStep rung of the ladder (only used by the socratic tutor)
   * @param expectedSolution reference solution, only for leak detection, may be null
   * @param riskLevel declared risk level of the tutor request
   * @param studentMessage message of the student, may be null
   * @param language response language */
  public record Review(Assistance assistance, int hintStep, String expectedSolution, String riskLevel,
      String studentMessage, String language) { }

  /** @param review answer context
   * @param response model answer
   * @return the verdict, or {@code null} when the answer goes through as is */
  public Verdict review(Review review, String response) {
    Predicate<FencedCode.Block> allowed = allowedBlocks(review);
    if (allowed == null) {
      return base.review(response, review.expectedSolution(), review.riskLevel(), review.studentMessage(),
          review.language());
    }
    if (base.revealsExpectedSolution(response, review.expectedSolution(), review.studentMessage())) {
      return new Verdict(OutputAntiLeakGuard.safeReplacement(review.language()), Reason.SOLUTION);
    }
    List<String> kept = new ArrayList<>();
    String masked = mask(response, allowed, kept);
    if (kept.isEmpty()) {
      return base.review(response, null, riskFor(review), review.studentMessage(), review.language());
    }
    Verdict verdict = base.review(masked, null, riskFor(review), review.studentMessage(), review.language());
    if (verdict == null) {
      return null;
    }
    return verdict.reason() == Reason.CODE_HIDDEN
        ? new Verdict(unmask(verdict.message(), kept), Reason.CODE_HIDDEN)
        : verdict;
  }

  private static String riskFor(Review review) {
    return review.assistance().allowsCodeBlocks() ? NEUTRAL_RISK : review.riskLevel();
  }

  // The predicate of blocks the level lets through, or null when none.
  private Predicate<FencedCode.Block> allowedBlocks(Review review) {
    if (review.assistance().allowsCodeBlocks()) {
      return block -> block.lines() <= maxBlockLines;
    }
    if (review.hintStep() >= HintStep.SKELETON) {
      return block -> block.lines() <= maxBlockLines
          && (PSEUDOCODE_TAGS.contains(block.language()) || SkeletonCode.isSkeleton(block.body()));
    }
    if (review.hintStep() >= HintStep.PSEUDOCODE) {
      return block -> block.lines() <= maxBlockLines && PSEUDOCODE_TAGS.contains(block.language());
    }
    return null;
  }

  private static String mask(String response, Predicate<FencedCode.Block> allowed, List<String> kept) {
    StringBuilder out = new StringBuilder();
    int cursor = 0;
    for (FencedCode.Block block : FencedCode.blocks(response)) {
      if (!allowed.test(block)) {
        continue;
      }
      out.append(response, cursor, block.start()).append(MASK).append(kept.size()).append('\u00a7');
      kept.add(response.substring(block.start(), block.end()));
      cursor = block.end();
    }
    return out.append(response.substring(cursor)).toString();
  }

  private static String unmask(String text, List<String> kept) {
    String restored = text;
    for (int index = 0; index < kept.size(); index++) {
      restored = restored.replace(MASK + index + '\u00a7', kept.get(index));
    }
    return restored;
  }
}
