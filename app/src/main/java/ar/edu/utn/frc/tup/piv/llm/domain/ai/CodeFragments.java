package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** Fingerprints of the code blocks an answer hands to the student. Only fingerprints are kept by default:
 * the platform can tell later whether the student pasted a returned block without storing the block. */
@SuppressWarnings("PMD.CommentSize")
public final class CodeFragments {
  /** Prefix of every fingerprint. */
  public static final String PREFIX = "sha256:";
  /** Block comments. */
  private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*[\\s\\S]*?\\*/");
  /** Line comments of the C family. */
  private static final Pattern LINE_COMMENT = Pattern.compile("//[^\\n]*");
  /** Hash comment lines. */
  private static final Pattern HASH_COMMENT = Pattern.compile("(?m)^\\s*#[^\\n]*$");
  /** Any run of whitespace. */
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  private CodeFragments() { }

  /** One returned block.
   * @param language language tag of the block, may be empty
   * @param lines non-blank lines
   * @param fingerprint hash of the block as returned
   * @param normalizedFingerprint hash of the block without comments and whitespace differences */
  public record Fragment(String language, int lines, String fingerprint, String normalizedFingerprint) { }

  /** @param content final answer text, after the output filter
   * @return one fragment per fenced block, in order */
  public static List<Fragment> of(String content) {
    return FencedCode.blocks(content).stream()
        .map(block -> new Fragment(block.language(), block.lines(), hash(block.body().strip()),
            hash(normalize(block.body()))))
        .toList();
  }

  /** @param code block body
   * @return the body without comments and with collapsed whitespace */
  public static String normalize(String code) {
    String text = BLOCK_COMMENT.matcher(code).replaceAll(" ");
    text = LINE_COMMENT.matcher(text).replaceAll(" ");
    text = HASH_COMMENT.matcher(text).replaceAll(" ");
    return WHITESPACE.matcher(text).replaceAll(" ").strip();
  }

  /** @param text text to hash
   * @return {@code sha256:} followed by the lower-case hex digest */
  public static String hash(String text) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      return PREFIX + HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
