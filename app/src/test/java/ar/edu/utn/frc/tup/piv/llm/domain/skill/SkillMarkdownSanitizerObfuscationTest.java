package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SkillMarkdownSanitizerObfuscationTest {
  private final SkillMarkdownSanitizer sanitizer =
      new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096));

  @ParameterizedTest
  @MethodSource("obfuscatedDestinations")
  void rejectsObfuscatedExternalDestinations(String destination) {
    assertThatThrownBy(() -> sanitizer.sanitize("[link](" + destination + ")"))
        .isInstanceOf(SkillContentRejected.class)
        .satisfies(error -> assertThat(((SkillContentRejected) error).ruleCode())
            .isEqualTo("EXTERNAL_LINK"));
  }

  @ParameterizedTest
  @MethodSource("relativeDestinations")
  void acceptsRelativeDestinationsAcrossMarkdownLinkForms(String destination) {
    String markdown = "[inline](" + destination + ")\n\n[reference][guide]\n\n"
        + "[guide]: " + destination;

    assertThat(sanitizer.sanitize(markdown).markdown()).isEqualTo(markdown);
  }

  @ParameterizedTest
  @MethodSource("externalDefinitions")
  void rejectsExternalReferenceDefinitionsAndAutolinks(String markdown) {
    assertThatThrownBy(() -> sanitizer.sanitize(markdown))
        .isInstanceOf(SkillContentRejected.class)
        .satisfies(error -> assertThat(((SkillContentRejected) error).ruleCode())
            .isEqualTo("EXTERNAL_LINK"));
  }

  @org.junit.jupiter.api.Test
  void coversMalformedAndNamedEncodingBranches() {
    assertThat(sanitizer.sanitize("[amp](&amp;)\n[lt](&lt;)\n[gt](&gt;)").markdown())
        .contains("[amp]");
    assertThat(sanitizer.sanitize("[quote](docs/&quot;x)\n[apos](docs/&apos;x)\n"
        + "[nbsp](docs/&nbsp;x)")
        .markdown()).contains("[quote]");
    assertThat(sanitizer.sanitize("[unknown](&unknown;)\n[bad](&#xZZ;)\n[bad2](&#999999999;)")
        .markdown()).contains("unknown");
    assertThat(sanitizer.sanitize("[bad-percent](docs/%ZZ)\n[title](docs/a \"title\")")
        .markdown()).contains("title");
    assertThat(sanitizer.sanitize("[guide][ok]\n\n[ok]: docs/a 'title'").markdown())
        .contains("[guide]");
  }

  private static Stream<Arguments> obfuscatedDestinations() {
    return Stream.of(
        Arguments.of("java\tscript:alert(1)"),
        Arguments.of("java\nscript:alert(1)"),
        Arguments.of("java\rscript:alert(1)"),
        Arguments.of("java\u00a0script:alert(1)"),
        Arguments.of("java\u200bscript:alert(1)"),
        Arguments.of("&#106;&#97;vascript:alert(1)"),
        Arguments.of("&#x6A;&#x61;vascript:alert(1)"),
        Arguments.of("%6A%61vascript:alert(1)"),
        Arguments.of("JaVaScRiPt:alert(1)"),
        Arguments.of("java\\script:alert(1)"),
        Arguments.of("//example.com/doc"),
        Arguments.of("data:text/html,alert(1)"),
        Arguments.of("vbscript:alert(1)"),
        Arguments.of("file:///etc/passwd"));
  }

  private static Stream<Arguments> relativeDestinations() {
    return Stream.of(
        Arguments.of("docs/guia.md"),
        Arguments.of("./a"),
        Arguments.of("../b"),
        Arguments.of("#seccion"),
        Arguments.of("a?b=c"));
  }

  private static Stream<Arguments> externalDefinitions() {
    return Stream.of(
        Arguments.of("[remote][guide]\n\n[guide]: java%73cript:alert(1)"),
        Arguments.of("<https://example.com>"),
        Arguments.of("<HTTP://EXAMPLE.COM>"));
  }
}
