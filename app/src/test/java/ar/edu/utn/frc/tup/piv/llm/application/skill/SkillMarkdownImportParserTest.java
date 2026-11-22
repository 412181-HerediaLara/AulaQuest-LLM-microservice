package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SkillMarkdownImportParserTest {
  private final SkillMarkdownImportParser parser = new SkillMarkdownImportParser(
      java.util.Locale.ROOT);

  @Test
  void parsesAllowedFrontMatterAndMarkdown() {
    var result = parser.parse(("---\nskill_key: code-review\nname: Code review\n"
        + "description: Revisa calidad\nvisibility: PRIVATE\n---\n# Instrucciones")
        .getBytes(StandardCharsets.UTF_8));

    assertThat(result.skillKey()).isEqualTo("code-review");
    assertThat(result.visibility()).isEqualTo("PRIVATE");
    assertThat(result.markdown()).isEqualTo("# Instrucciones");
  }

  @Test
  void unquotedValuesMayContainAmpersandBracketsBracesAndAsterisks() {
    var result = parser.parse(("---\nskill_key: revision-dura\nname: Revisión & [paso] {1} *clave*\n"
        + "description: Usa & y * y [ok] {x}\nvisibility: PRIVATE\n---\n# Instrucciones")
        .getBytes(StandardCharsets.UTF_8));

    assertThat(result.name()).isEqualTo("Revisión & [paso] {1} *clave*");
    assertThat(result.description()).isEqualTo("Usa & y * y [ok] {x}");
  }

  @Test
  void quotedValuesKeepTheSameCharactersAndTheirQuotesAreRemoved() {
    var result = parser.parse(("---\nskill_key: revision\nname: \"A & [b] {c} *d*\"\n"
        + "visibility: PUBLIC\n---\n# Instrucciones").getBytes(StandardCharsets.UTF_8));

    assertThat(result.name()).isEqualTo("A & [b] {c} *d*");
    assertThat(result.visibility()).isEqualTo("PUBLIC");
  }

  @Test
  void rejectsMissingOrUnsafeFrontMatter() {
    assertThatThrownBy(() -> parser.parse("# Sin metadata".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
    assertThatThrownBy(() -> parser.parse(("---\nskill_key: review\nname: Review\n"
        + "visibility: PRIVATE\nextra: nope\n---\n# Safe").getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(SkillManagementService.SkillRequestInvalidException.class);
  }
}
