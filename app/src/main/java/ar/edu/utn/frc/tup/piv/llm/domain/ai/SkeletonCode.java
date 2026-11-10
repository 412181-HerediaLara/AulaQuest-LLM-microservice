package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.regex.Pattern;

/** Decides whether a code block is a skeleton with gaps: structure and
 * signatures are fine, but every statement has to be a hole the student
 * fills in. A marker in a comment does not make a statement a hole. */
final class SkeletonCode {
  /** Marks a hole the student has to fill. Three dots are a hole only when
   * they stand alone: a spread ({@code ...a}) or varargs ({@code T... x}) is
   * code. */
  private static final Pattern GAP = Pattern.compile(
      "_{3,}|(?<![\\w\\])])\\.{3}(?![\\w\\[({])|…|TODO|\\?\\?\\?|<[^>\\n]*\\?>|/\\*\\s*\\*/");
  /** Comment lines in the usual syntaxes. */
  private static final Pattern COMMENT = Pattern.compile("^\\s*(//|#|/\\*|\\*|--)");
  /** A comment at the end of a line of code. */
  private static final Pattern TRAILING_COMMENT = Pattern.compile("\\s+(//|#|--).*$");
  /** Statements that only stand for missing code. */
  private static final Pattern PLACEHOLDER = Pattern.compile(
      "^\\s*(pass|\\.\\.\\.|…|return;?|todo!\\(\\)|unimplemented!\\(\\)|raise NotImplementedError.*"
          + "|throw new UnsupportedOperationException.*)\\s*;?\\s*$");
  /** Lines that only open or close structure. */
  private static final Pattern STRUCTURE_END = Pattern.compile("(\\{|:)\\s*$|^\\s*[})\\]]+[;,]?\\s*$");
  /** Declarations, imports and annotations that carry no statement. */
  private static final Pattern DECLARATION = Pattern.compile(
      "^\\s*(?:(?:public|private|protected|static|final|abstract|class|interface|record|enum|def|"
          + "function|fn|func|else|try|finally|do)\\b|@|import\\s|package\\s|#include|using\\s)");
  /** Statement terminator of brace languages. */
  private static final String TERMINATOR = ";";

  private SkeletonCode() { }

  /** @param body block body
   * @return {@code true} when it has a gap and no complete statement */
  static boolean isSkeleton(String body) {
    boolean gap = false;
    for (String line : body.split("\\R")) {
      if (line.isBlank() || COMMENT.matcher(line).find()) {
        continue;
      }
      String code = TRAILING_COMMENT.matcher(line).replaceAll("");
      if (isGap(line, code)) {
        gap = true;
      } else if (!isStructure(code)) {
        return false;
      }
    }
    return gap;
  }

  // A hole in the code itself, or a marked line that only holds a placeholder.
  private static boolean isGap(String line, String code) {
    return GAP.matcher(code).find()
        || GAP.matcher(line).find() && (code.isBlank() || PLACEHOLDER.matcher(code).find());
  }

  private static boolean isStructure(String line) {
    return STRUCTURE_END.matcher(line).find()
        || DECLARATION.matcher(line).find() && !line.stripTrailing().endsWith(TERMINATOR);
  }
}
