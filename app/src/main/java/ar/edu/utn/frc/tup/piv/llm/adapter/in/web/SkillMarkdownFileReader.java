package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillMarkdownImportParser;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import org.springframework.web.multipart.MultipartFile;

/** Reads a constrained Markdown skill file from a multipart request. */
final class SkillMarkdownFileReader {
  /** Parser for the accepted Markdown structure. */
  private final SkillMarkdownImportParser parser;

  /** Creates the multipart reader.
   * @param parserParam constrained front matter parser
   */
  SkillMarkdownFileReader(SkillMarkdownImportParser parserParam) {
    this.parser = Objects.requireNonNull(parserParam, "parserParam");
  }

  /** Parses an uploaded Markdown file.
   * @param file multipart input
   * @return imported metadata and Markdown body
   */
  SkillMarkdownImportParser.ImportedSkill parse(MultipartFile file) {
    if (file == null || file.isEmpty() || !isMarkdownFile(file)) {
      throw new SkillManagementService.SkillRequestInvalidException("SKILL_IMPORT_FILE_INVALID");
    }
    try {
      return parser.parse(file.getBytes());
    } catch (IOException exception) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "SKILL_IMPORT_FILE_UNREADABLE", exception);
    }
  }

  private static boolean isMarkdownFile(MultipartFile file) {
    String name = file.getOriginalFilename();
    if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".md")) {
      return false;
    }
    String type = file.getContentType();
    return type == null || type.isBlank() || "text/markdown".equalsIgnoreCase(type)
        || "text/plain".equalsIgnoreCase(type);
  }
}
