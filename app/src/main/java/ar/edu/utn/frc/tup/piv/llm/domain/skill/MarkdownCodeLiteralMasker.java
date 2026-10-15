package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.Parser;

/** Masks Markdown code nodes while retaining source offsets and line breaks. */
final class MarkdownCodeLiteralMasker {
  /** Line-feed marker used to preserve Markdown source offsets. */
  private static final char LINE_FEED = '\n';

  private MarkdownCodeLiteralMasker() { }

  static String maskCodeLiterals(String source, Parser parser) {
    StringBuilder masked = new StringBuilder(source);
    int[] lineOffsets = lineOffsets(source);
    parser.parse(source).accept(new AbstractVisitor() {
      @Override
      public void visit(Code code) {
        maskNode(code, source, masked, lineOffsets);
      }

      @Override
      public void visit(FencedCodeBlock block) {
        maskNode(block, source, masked, lineOffsets);
      }

      @Override
      public void visit(IndentedCodeBlock block) {
        maskNode(block, source, masked, lineOffsets);
      }
    });
    return masked.toString();
  }

  private static void maskNode(Node node, String source, StringBuilder masked, int... offsets) {
    for (SourceSpan span : node.getSourceSpans()) {
      int start = offsets[span.getLineIndex()] + span.getColumnIndex();
      blank(masked, start, Math.min(source.length(), start + span.getLength()));
    }
  }

  private static int[] lineOffsets(String source) {
    int lines = 1;
    for (int index = 0; index < source.length(); index++) {
      if (source.charAt(index) == LINE_FEED) {
        lines++;
      }
    }
    int[] offsets = new int[lines];
    int line = 1;
    for (int index = 0; index < source.length(); index++) {
      if (source.charAt(index) == LINE_FEED && line < lines) {
        offsets[line++] = index + 1;
      }
    }
    return offsets;
  }

  private static void blank(StringBuilder value, int start, int end) {
    for (int index = start; index < end; index++) {
      if (value.charAt(index) != '\n' && value.charAt(index) != '\r') {
        value.setCharAt(index, ' ');
      }
    }
  }

}
