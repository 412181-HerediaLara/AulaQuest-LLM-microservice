package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ToxicityUrlsTest {

  @Test
  void aMissingOrBlankUrlIsNotSafe() {
    assertThat(ToxicityUrls.isSafe(null)).isFalse();
    assertThat(ToxicityUrls.isSafe("   ")).isFalse();
  }

  @Test
  void surroundingSpacesAreIgnored() {
    assertThat(ToxicityUrls.isSafe("  https://toxicity.example.com  ")).isTrue();
  }

  @Test
  void plainHttpIsOnlyAcceptedTowardsLoopback() {
    assertThat(ToxicityUrls.isSafe("http://localhost:8080")).isTrue();
    assertThat(ToxicityUrls.isSafe("http://127.0.0.1:8080")).isTrue();
    assertThat(ToxicityUrls.isSafe("http://toxicity.example.com")).isFalse();
    assertThat(ToxicityUrls.isSafe("http://127.0.0.1.evil.example")).isFalse();
  }
}
