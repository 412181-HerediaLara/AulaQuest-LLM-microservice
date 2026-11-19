package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FencedCode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Output filter over an answer that arrives in pieces. Prose goes out one
 * checked line at a time; a code block only once closed and reviewed. Every
 * piece is checked, joined to all the text already out, against the expected
 * solution: a leak releases the safe notice instead and ends the stream. */
final class AssistantStreamGuard {
  /** Code fence. */
  private static final String FENCE = "```";
  /** Line break. */
  private static final char NEWLINE = '\n';
  /** Line break as text. */
  private static final String LINE_BREAK = "\n";

  /** guard. */
  private final AssistanceGuard guard;
  /** review. */
  private final AssistanceGuard.Review review;
  /** Base filter: code-shaped lines and the expected solution. */
  private final OutputAntiLeakGuard base = new OutputAntiLeakGuard();
  /** sink. */
  private final Consumer<String> sink;
  /** hidden marker. */
  private final String hiddenMarker;
  /** Text received and not released yet. */
  private String pending = "";
  /** Text released to the sink, which is what the student sees. */
  private String released = "";
  /** in block. */
  private boolean inBlock;
  /** Whether a leak ended the stream. */
  private boolean stopped;
  /** Lo más severo que hizo el filtro sobre lo liberado. */
  private GuardAction applied = GuardAction.NONE;

  /** @param guardParam filter of the level
   * @param reviewParam level, expected solution and language of the review
   * @param sinkParam receives the text that is safe to show */
  AssistantStreamGuard(AssistanceGuard guardParam, AssistanceGuard.Review reviewParam,
      Consumer<String> sinkParam) {
    this.guard = guardParam;
    this.review = reviewParam;
    this.sink = sinkParam;
    this.hiddenMarker = OutputAntiLeakGuard.hiddenCode(reviewParam.language());
  }

  /** @param delta next fragment of the model's text */
  void accept(String delta) {
    if (stopped) {
      return;
    }
    pending = pending + delta;
    boolean progress = true;
    while (progress && !stopped) {
      progress = inBlock ? closeBlock() : releaseProse();
    }
  }

  /** Releases what is left; an unclosed block is reviewed as a block. */
  void finish() {
    if (inBlock) {
      String open = pending.endsWith(LINE_BREAK) ? pending : pending + LINE_BREAK;
      emitBlock(open + FENCE);
    } else if (!pending.isEmpty()) {
      emit(proseLine(pending));
    }
    pending = "";
    inBlock = false;
  }

  /** @return everything released so far, which is what the student sees */
  String emitted() {
    return released;
  }

  /** @return whether any text was released */
  boolean hasEmitted() {
    return !released.isEmpty();
  }

  /** @return whether text or an open block waits to be released */
  boolean hasPending() {
    return inBlock || !pending.isEmpty();
  }

  // Outside a block: release complete lines up to a fence; a fence opens a block.
  private boolean releaseProse() {
    int fence = pending.indexOf(FENCE);
    int limit = fence >= 0 ? fence : pending.lastIndexOf(NEWLINE) + 1;
    if (limit > 0) {
      String lines = pending.substring(0, limit);
      pending = pending.substring(limit);
      releaseLines(lines);
    }
    if (fence >= 0 && !stopped) {
      inBlock = true;
      return true;
    }
    return false;
  }

  // Inside a block: wait for the closing fence, after the opening line.
  private boolean closeBlock() {
    int openingEnd = pending.indexOf(NEWLINE);
    int close = openingEnd < 0 ? -1 : pending.indexOf(FENCE, openingEnd + 1);
    if (close < 0) {
      return false;
    }
    int end = close + FENCE.length();
    String block = pending.substring(0, end);
    pending = pending.substring(end);
    inBlock = false;
    emitBlock(block);
    return true;
  }

  private void emitBlock(String block) {
    var verdict = guard.review(review, block);
    if (verdict == null) {
      emit(block);
    } else if (verdict.reason() == OutputAntiLeakGuard.Reason.SOLUTION) {
      stop();
    } else {
      note(GuardAction.of(verdict.reason()));
      emit(verdict.message());
    }
  }

  private void releaseLines(String text) {
    int from = 0;
    while (from < text.length() && !stopped) {
      int newline = text.indexOf(NEWLINE, from);
      int to = newline < 0 ? text.length() : newline + 1;
      emit(proseLine(text.substring(from, to)));
      from = to;
    }
  }

  private String proseLine(String line) {
    boolean ends = line.endsWith(LINE_BREAK);
    String body = ends ? line.substring(0, line.length() - 1) : line;
    // AGENT writes code and config in prose too; its blocks keep the cap and every
    // piece is still checked against the expected solution in emit().
    if (review.assistance() == Assistance.AGENT || !base.looksLikeCode(body, true)) {
      return line;
    }
    note(GuardAction.TRIMMED);
    return ends ? hiddenMarker + LINE_BREAK : hiddenMarker;
  }

  private void note(GuardAction observed) {
    applied = GuardAction.mostSevere(applied, observed);
  }

  /** @return lo más severo que hizo el filtro sobre lo liberado */
  GuardAction action() {
    return applied;
  }

  /** @return whether a leak of the expected solution ended the stream */
  boolean leaked() {
    return stopped;
  }

  // Nothing goes out that, joined to the text already out, reveals the
  // solution: as a whole, or as the code of all its blocks put together.
  private void emit(String text) {
    if (text.isEmpty() || stopped) {
      return;
    }
    String candidate = released + text;
    String code = FencedCode.blocks(candidate).stream().map(FencedCode.Block::body)
        .collect(Collectors.joining("\n"));
    if (reveals(candidate) || !code.isEmpty() && reveals(code)) {
      stop();
      return;
    }
    release(text);
  }

  private boolean reveals(String text) {
    return base.revealsExpectedSolution(text, review.expectedSolution(), review.studentMessage());
  }

  private void stop() {
    String notice = OutputAntiLeakGuard.safeReplacement(review.language());
    boolean fresh = released.isEmpty() || released.endsWith(LINE_BREAK);
    release(fresh ? notice : LINE_BREAK + notice);
    stopped = true;
    note(GuardAction.SOLUTION_HIDDEN);
    pending = "";
    inBlock = false;
  }

  private void release(String text) {
    released = released + text;
    sink.accept(text);
  }
}
