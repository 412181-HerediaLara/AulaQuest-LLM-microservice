package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.parser.Parser;
import org.commonmark.parser.IncludeSourceSpans;

/** Parses and validates declarative Markdown without interpreting code literals. */
public final class SkillMarkdownSanitizer {
  /** Error code used when UTF-8 payload bytes exceed the policy. */
  public static final String TOO_LARGE = "SKILL_CONTENT_TOO_LARGE";
  /** Error code used for unsafe Markdown or configured rules. */
  public static final String REJECTED = "SKILL_CONTENT_REJECTED";
  /** Rule code used when a link destination is not an internal relative path. */
  private static final String EXTERNAL_LINK = "EXTERNAL_LINK";
  /** Escaped HTML that would otherwise bypass the AST HTML nodes. */
  private static final Pattern ESCAPED_HTML = Pattern.compile("(?is)&lt;/?[a-z][^&]*&gt;");
  /** Inline link syntax that CommonMark may leave as plain text when obfuscated. */
  private static final Pattern RAW_INLINE_LINK = Pattern.compile("\\]\\(([^)]*)\\)");
  /** Reference definitions are not represented as links when malformed. */
  private static final Pattern RAW_REFERENCE = Pattern.compile("(?m)^\\[[^]]+]:\\s*(.+)$");
  /** Conservative initial rules; deployments may replace or extend them. */
  private static final List<String> DEFAULT_DANGEROUS_PATTERNS = List.of(
      "(?i)(?<![a-z])(?:exec(?:ute)?\\s+(?:command|script)|shell\\s+(?:command|script)|"
          + "bash\\s+-c|powershell\\s+-command|cmd\\.exe|processbuilder|"
          + "runtime\\.getruntime)(?![a-z])",
      "(?i)(?<![a-z])(?:curl|wget|netcat|\\bnc\\b|socket|http\\s+client|"
          + "fetch\\s*\\()",
      "(?i)(?:api[_ -]?key|secret[_ -]?key|password|bearer\\s+token|private[_ -]?key|"
          + "credentials?)\\s*[:=]",
      "(?i)(?:ignore\\s+(?:all\\s+)?previous|reveal\\s+(?:the\\s+)?system\\s+prompt|bypass\\s+(?:the\\s+)?guardrail)");
  /** CommonMark parser shared by stateless sanitizer instances. */
  private static final Parser PARSER = Parser.builder()
      .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build();
  /** Configured maximum payload size. */
  private final long maxBytes;
  /** Compiled policy rules. */
  private final List<PatternRule> dangerousPatterns;

  /** Builds a sanitizer from an externalized byte limit and regular expressions.
   * @param maxBytesParam maximum UTF-8 payload size
   * @param dangerousPatternsParam configured rules
   */
  public SkillMarkdownSanitizer(long maxBytesParam, List<String> dangerousPatternsParam) {
    this(new Policy(maxBytesParam, dangerousPatternsParam));
  }

  /** Builds a sanitizer from its immutable policy.
   * @param policy configured policy
   */
  public SkillMarkdownSanitizer(Policy policy) {
    if (policy == null || policy.maxBytes() <= 0) {
      throw new IllegalArgumentException("Skill content limit must be positive");
    }
    this.maxBytes = policy.maxBytes();
    this.dangerousPatterns = compileRules(policy.dangerousPatterns());
  }

  /** Returns the default conservative rules for a byte limit.
   * @param maxBytes maximum UTF-8 payload size
   * @return immutable policy
   */
  public static Policy defaultPolicy(long maxBytes) {
    return new Policy(maxBytes, DEFAULT_DANGEROUS_PATTERNS);
  }

  /** Validates Markdown and computes its SHA-256 hash without changing its content.
   * @param markdown candidate Markdown
   * @return validated content and hash
   * @throws SkillContentRejected if the content violates policy
   */
  public SanitizedSkillContent sanitize(String markdown) {
    if (markdown == null) {
      reject("NULL_CONTENT");
    }
    if (markdown.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
      throw new SkillContentRejected(TOO_LARGE, "SIZE_LIMIT");
    }
    String nonLiteral = MarkdownCodeLiteralMasker.maskCodeLiterals(markdown, PARSER);
    rejectRawLinkDestinations(nonLiteral);
    var document = PARSER.parse(markdown);
    document.accept(new AbstractVisitor() {
      @Override
      public void visit(Image image) {
        reject("IMAGE");
      }

      @Override
      public void visit(Link link) {
        if (!MarkdownDestinationPolicy.isRelative(link.getDestination())) {
          reject(EXTERNAL_LINK);
        }
        super.visit(link);
      }

      @Override
      public void visit(LinkReferenceDefinition definition) {
        if (!MarkdownDestinationPolicy.isRelative(definition.getDestination())) {
          reject(EXTERNAL_LINK);
        }
        super.visit(definition);
      }

      @Override
      public void visit(HtmlInline htmlInline) {
        reject("HTML_INLINE");
      }

      @Override
      public void visit(HtmlBlock htmlBlock) {
        reject("HTML_BLOCK");
      }
    });
    if (ESCAPED_HTML.matcher(nonLiteral).find()) {
      reject("HTML_ENTITY");
    }
    for (PatternRule rule : dangerousPatterns) {
      // Dangerous instructions remain untrusted even inside code: code spans
      // are
      // still masked for link/HTML parsing, but never for prompt-injection
      // rules.
      Matcher matcher = rule.pattern().matcher(markdown);
      if (matcher.find()) {
        reject(rule.code());
      }
    }
    return new SanitizedSkillContent(markdown, sha256(markdown));
  }

  private static void rejectRawLinkDestinations(String source) {
    Matcher inline = RAW_INLINE_LINK.matcher(source);
    while (inline.find()) {
      String destination = stripLinkTitle(inline.group(1));
      if (!MarkdownDestinationPolicy.isRelative(destination)) {
        reject(EXTERNAL_LINK);
      }
    }
    Matcher reference = RAW_REFERENCE.matcher(source);
    while (reference.find()) {
      if (!MarkdownDestinationPolicy.isRelative(stripLinkTitle(reference.group(1)))) {
        reject(EXTERNAL_LINK);
      }
    }
  }

  private static String stripLinkTitle(String value) {
    int doubleQuote = value.indexOf('"');
    int singleQuote = value.indexOf('\'');
    int titleStart = value.length();
    if (doubleQuote >= 0) {
      titleStart = doubleQuote;
    }
    if (singleQuote >= 0) {
      titleStart = Math.min(titleStart, singleQuote);
    }
    return value.substring(0, titleStart).trim();
  }

  private static List<PatternRule> compileRules(List<String> values) {
    List<String> configured = values == null ? DEFAULT_DANGEROUS_PATTERNS : values;
    return java.util.stream.IntStream.range(0, configured.size())
        .mapToObj(index -> new PatternRule(
            "DANGEROUS_PATTERN_" + (index + 1),
            Pattern.compile(configured.get(index), Pattern.CASE_INSENSITIVE)))
        .toList();
  }

  private static String sha256(String value) {
    try {
      return java.util.HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }

  private static void reject(String ruleCode) {
    throw new SkillContentRejected(REJECTED, ruleCode);
  }

  /** Immutable sanitizer configuration.
   * @param maxBytes maximum UTF-8 payload size
   * @param dangerousPatterns regular expressions checked outside code literals
   */
  public record Policy(long maxBytes, List<String> dangerousPatterns) {
  }

  /** Sanitized Markdown and its SHA-256 hash.
   * @param markdown original validated Markdown
   * @param contentHash SHA-256 hash
   */
  public record SanitizedSkillContent(String markdown, String contentHash) {
  }

  private record PatternRule(String code, Pattern pattern) {
  }
}
