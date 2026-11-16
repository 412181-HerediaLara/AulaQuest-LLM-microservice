package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MarkdownDestinationPolicyTest {

  @ParameterizedTest
  @ValueSource(strings = {
      "docs/readme.md", "./a.md", "../a.md", "a.md#section", "a.md?x=1", "/abs/path", "#anchor",
      "dir/file:name.md"})
  void acceptsRelativeDestinations(String destination) {
    assertThat(MarkdownDestinationPolicy.isRelative(destination)).as(destination).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://evil.test", "http://evil.test", "javascript:alert(1)", "mailto:a@b.c",
      "//evil.test/x", "dir\\file", "www.evil.test", "WWW.evil.test", ""})
  void rejectsAbsoluteOrDangerousDestinations(String destination) {
    assertThat(MarkdownDestinationPolicy.isRelative(destination)).as(destination).isFalse();
  }

  @Test
  void rejectsNull() {
    assertThat(MarkdownDestinationPolicy.isRelative(null)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "java&#115;cript:alert(1)",
      "java&#x73;cript:alert(1)",
      "java%73cript:alert(1)",
      "java%2573cript:alert(1)",
      "java\u200Bscript:alert(1)",
      "\uFEFFjavascript:alert(1)",
      "java\tscript:alert(1)",
      "java\nscript:alert(1)",
      "htt&#112;s://evil.test",
      "&#x2F;&#x2F;evil.test"})
  void rejectsObfuscatedSchemes(String destination) {
    assertThat(MarkdownDestinationPolicy.isRelative(destination)).as(destination).isFalse();
  }

  @Test
  void malformedEntitiesAreLeftAlone() {
    // Unknown, out-of-range and bare ampersands must not throw nor be mistaken for a scheme.
    assertThat(MarkdownDestinationPolicy.isRelative("a&unknown;b.md")).isTrue();
    assertThat(MarkdownDestinationPolicy.isRelative("a&#99999999999999;b.md")).isTrue();
    assertThat(MarkdownDestinationPolicy.isRelative("a&b.md")).isTrue();
  }
}
