package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.regex.Pattern;

/** Decides whether a code block is a skeleton with gaps: structure and signatures are
 * fine, but every statement has to be a hole the student fills in. */
@SuppressWarnings("PMD.CommentSize")
final class SkeletonCode {
  /** Marks a hole the student has to fill. */
  private static final Pattern GAP =
      Pattern.compile("_{3,}|\\.{3}|…|TODO|\\?\\?\\?|<[^>\\n]*\\?>|/\\*\\s*\\*/");
  /** Comment lines in the usual syntaxes. */
  private static final Pattern COMMENT = Pattern.compile("^\\s*(//|#|/\\*|\\*|--)");
  /** Lines that only open or close structure. */
  private static final Pattern STRUCTURE_END = Pattern.compile("(\\{|:)\\s*$|^\\s*[})\\]]+[;,]?\\s*$");
  /** Declarations, imports and annotations that carry no statement of their own. */
  private static final Pattern DECLARATION = Pattern.compile(
      "^\\s*(?:(?:public|private|protected|static|final|abstract|class|interface|record|enum|def|"
          + "function|fn|func|else|try|finally|do)\\b|@|import\\s|package\\s|#include|using\\s)");
  /** Statement terminator of brace languages. */
  private static final String TERMINATOR = ";";

  private SkeletonCode() { }

  /** @param body block body
   * @return {@code true} when it has at least one gap and no complete statement */
  static boolean isSkeleton(String body) {
    boolean gap = false;
    for (String line : body.split("\\R")) {
      if (line.isBlank() || COMMENT.matcher(line).find()) {
        continue;
      }
      if (GAP.matcher(line).find()) {
        gap = true;
      } else if (!isStructure(line)) {
        return false;
      }
    }
    return gap;
  }

  private static boolean isStructure(String line) {
    return STRUCTURE_END.matcher(line).find()
        || DECLARATION.matcher(line).find() && !line.stripTrailing().endsWith(TERMINATOR);
  }
}
