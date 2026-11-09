package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import java.util.function.Consumer;

/** Applies the output filter to an answer that arrives in pieces, without weakening it.
 * Prose is released one complete line at a time, and a line shaped like code is replaced by the hidden-code
 * marker. A fenced code block is held until its closing fence arrives and is released only after the whole
 * block went through {@link AssistanceGuard} (line cap, expected solution), or replaced by what the guard
 * returns. Nothing the guard would hide ever reaches the sink. */
@SuppressWarnings({"PMD.AvoidFieldNameMatchingMethodName", "PMD.AvoidStringBufferField", "PMD.CommentSize"})
final class AssistantStreamGuard {
  /** Code fence. */
  private static final String FENCE = "```";
  /** Line break. */
  private static final char NEWLINE = '\n';

  /** guard. */
  private final AssistanceGuard guard;
  /** review. */
  private final AssistanceGuard.Review review;
  /** lines. */
  private final OutputAntiLeakGuard lines = new OutputAntiLeakGuard();
  /** sink. */
  private final Consumer<String> sink;
  /** hidden marker. */
  private final String hiddenMarker;
  /** pending. */
  private final StringBuilder pending = new StringBuilder();
  /** emitted. */
  private final StringBuilder emitted = new StringBuilder();
  /** in block. */
  private boolean inBlock;

  /** @param guardParam filter of the level
   * @param reviewParam context of the review (level, expected solution, language)
   * @param sinkParam receives the text that is safe to show */
  AssistantStreamGuard(AssistanceGuard guardParam, AssistanceGuard.Review reviewParam, Consumer<String> sinkParam) {
    this.guard = guardParam;
    this.review = reviewParam;
    this.sink = sinkParam;
    this.hiddenMarker = OutputAntiLeakGuard.hiddenCode(reviewParam.language());
  }

  /** @param delta next fragment of the model's text */
  void accept(String delta) {
    pending.append(delta);
    boolean progress = true;
    while (progress) {
      progress = inBlock ? closeBlock() : releaseProse();
    }
  }

  /** Releases what is left when the stream ends; an unclosed block is reviewed as a block. */
  void finish() {
    if (inBlock) {
      String open = pending.toString();
      emitBlock(open + (open.charAt(open.length() - 1) == NEWLINE ? "" : String.valueOf(NEWLINE)) + FENCE);
    } else if (pending.length() > 0) {
      emit(proseLine(pending.toString()));
    }
    pending.setLength(0);
    inBlock = false;
  }

  /** @return everything released so far, which is the answer the student sees */
  String emitted() {
    return emitted.toString();
  }

  /** @return whether any text was released */
  boolean hasEmitted() {
    return emitted.length() > 0;
  }

  // Outside a block: release complete lines up to a fence, and switch to block mode at the fence.
  private boolean releaseProse() {
    String text = pending.toString();
    int fence = text.indexOf(FENCE);
    int limit = fence >= 0 ? fence : text.lastIndexOf(NEWLINE) + 1;
    if (limit > 0) {
      releaseLines(text.substring(0, limit));
      pending.delete(0, limit);
    }
    if (fence >= 0) {
      inBlock = true;
      return true;
    }
    return false;
  }

  // Inside a block: wait for the closing fence, which can only come after the opening line.
  private boolean closeBlock() {
    String text = pending.toString();
    int openingEnd = text.indexOf(NEWLINE);
    int close = openingEnd < 0 ? -1 : text.indexOf(FENCE, openingEnd + 1);
    if (close < 0) {
      return false;
    }
    int end = close + FENCE.length();
    emitBlock(text.substring(0, end));
    pending.delete(0, end);
    inBlock = false;
    return true;
  }

  private void emitBlock(String block) {
    var verdict = guard.review(review, block);
    emit(verdict == null ? block : verdict.message());
  }

  private void releaseLines(String text) {
    int from = 0;
    while (from < text.length()) {
      int newline = text.indexOf(NEWLINE, from);
      int to = newline < 0 ? text.length() : newline + 1;
      emit(proseLine(text.substring(from, to)));
      from = to;
    }
  }

  private String proseLine(String line) {
    String body = line.endsWith("\n") ? line.substring(0, line.length() - 1) : line;
    if (!lines.looksLikeCode(body, true)) {
      return line;
    }
    return hiddenMarker + (line.endsWith("\n") ? "\n" : "");
  }

  private void emit(String text) {
    if (!text.isEmpty()) {
      emitted.append(text);
      sink.accept(text);
    }
  }
}
