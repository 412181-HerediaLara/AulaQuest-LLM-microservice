package ar.edu.utn.frc.tup.piv.llm.application.skill;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Parses the YAML front matter accepted by Markdown skill imports.
 */
public final class SkillMarkdownImportParser {
  /** Metadata keys accepted from an imported file. */
  private static final Set<String> ALLOWED_KEYS =
      Set.of("skill_key", "name", "description", "visibility");
  /** Required metadata keys. */
  private static final Set<String> REQUIRED_KEYS = Set.of("skill_key", "name", "visibility");
  /** Length of the opening front matter delimiter. */
  private static final int OPENING_DELIMITER_LENGTH = 4;
  /** Length of the closing front matter delimiter. */
  private static final int CLOSING_DELIMITER_LENGTH = 5;
  /** Maximum human-readable skill name length. */
  private static final int MAX_NAME_LENGTH = 120;
  /** Maximum imported skill description length. */
  private static final int MAX_DESCRIPTION_LENGTH = 500;
  /** Repeated parser rejection code. */
  private static final String INVALID_FRONT_MATTER = "INVALID_FRONT_MATTER";
  /** Locale used for protocol-level case normalization. */
  private final Locale locale;

  /** Creates a parser with deterministic case normalization.
   * @param localeParam locale for protocol case normalization
   */
  public SkillMarkdownImportParser(Locale localeParam) {
    this.locale = Objects.requireNonNull(localeParam, "localeParam");
  }

  /** Parses UTF-8 bytes containing a front matter block followed by Markdown.
   * @param bytes file bytes received in the multipart payload
   * @return extracted metadata and Markdown body
   */
  public ImportedSkill parse(byte[] bytes) {
    String source = decode(bytes).replace("\r\n", "\n").replace('\r', '\n');
    if (source.startsWith("\uFEFF")) {
      source = source.substring(1);
    }
    if (!source.startsWith("---\n")) {
      throw invalid("FRONT_MATTER_REQUIRED");
    }
    int closing = source.indexOf("\n---\n", OPENING_DELIMITER_LENGTH);
    if (closing < 0) {
      throw invalid("FRONT_MATTER_UNTERMINATED");
    }
    Map<String, String> metadata = parseMetadata(source.substring(OPENING_DELIMITER_LENGTH, closing));
    String markdown = source.substring(closing + CLOSING_DELIMITER_LENGTH);
    if (markdown.isBlank()) {
      throw invalid("MARKDOWN_REQUIRED");
    }
    for (String key : REQUIRED_KEYS) {
      if (metadata.get(key) == null || metadata.get(key).isBlank()) {
        throw invalid("MISSING_" + key.toUpperCase(locale));
      }
    }
    String visibility = metadata.get("visibility").toUpperCase(locale);
    if (!"PUBLIC".equals(visibility) && !"PRIVATE".equals(visibility)) {
      throw invalid("INVALID_VISIBILITY");
    }
    String name = metadata.get("name");
    String description = metadata.getOrDefault("description", "");
    if (name.length() > MAX_NAME_LENGTH || description.length() > MAX_DESCRIPTION_LENGTH) {
      throw invalid("METADATA_TOO_LONG");
    }
    return new ImportedSkill(metadata.get("skill_key"), name, description, visibility, markdown);
  }

  private static Map<String, String> parseMetadata(String block) {
    Map<String, String> values = new LinkedHashMap<>();
    for (String line : block.split("\n", -1)) {
      if (line.isBlank() || line.startsWith("#")) {
        continue;
      }
      int separator = line.indexOf(':');
      if (separator <= 0) {
        throw invalid(INVALID_FRONT_MATTER);
      }
      String key = line.substring(0, separator).trim();
      String value = scalar(line.substring(separator + 1).trim());
      if (!ALLOWED_KEYS.contains(key) || values.putIfAbsent(key, value) != null) {
        throw invalid(INVALID_FRONT_MATTER);
      }
    }
    return values;
  }

  private static String scalar(String raw) {
    if (raw.startsWith("\"") || raw.endsWith("\"")) {
      if (raw.length() < 2 || !raw.endsWith("\"")) {
      throw invalid(INVALID_FRONT_MATTER);
      }
      return raw.substring(1, raw.length() - 1);
    }
    // Sin comillas el valor es texto plano: &, [, {, * y similares no son
    // sintaxis de YAML aquí, así que un nombre con ellos se acepta tal cual.
    return raw;
  }

  private static String decode(byte[] bytes) {
    try {
      return StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes == null ? new byte[0] : bytes))
          .toString();
    } catch (CharacterCodingException exception) {
      throw invalid("INVALID_UTF8", exception);
    }
  }

  private static SkillManagementService.SkillRequestInvalidException invalid(String rule) {
    return invalid(rule, null);
  }

  private static SkillManagementService.SkillRequestInvalidException invalid(String rule,
      Exception cause) {
    String message = "SKILL_IMPORT_" + rule;
    return cause == null
        ? new SkillManagementService.SkillRequestInvalidException(message)
        : new SkillManagementService.SkillRequestInvalidException(message, cause);
  }

  /** Parsed metadata and sanitized-candidate Markdown.
   * @param skillKey stable skill family identifier
   * @param name display name
   * @param description optional human-readable summary
   * @param visibility requested catalog visibility
   * @param markdown skill instructions body
   */
  public record ImportedSkill(
      String skillKey, String name, String description, String visibility, String markdown) { }
}
