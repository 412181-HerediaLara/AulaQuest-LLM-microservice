package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CodexJwtClaimsTest {
  @Test
  void readsTheResidencyFromTheAccountClaim() {
    String token = CodexTestSupport.jwt(
        "{\"https://api.openai.com/auth\":{\"chatgpt_data_residency\":\"eu\"}}");

    assertThat(CodexJwtClaims.residency(token)).isEqualTo("eu");
  }

  @Test
  void readsTheResidencyFromTheTokenRoot() {
    String token = CodexTestSupport.jwt("{\"chatgpt_compute_residency\":\"us\"}");

    assertThat(CodexJwtClaims.residency(token)).isEqualTo("us");
  }

  @Test
  void prefersTheDataResidencyOverTheComputeResidency() {
    String token = CodexTestSupport.jwt(
        "{\"chatgpt_compute_residency\":\"us\",\"chatgpt_data_residency\":\"eu\"}");

    assertThat(CodexJwtClaims.residency(token)).isEqualTo("eu");
  }

  @Test
  void aTokenWithoutTheClaimHasNoResidency() {
    assertThat(CodexJwtClaims.residency(CodexTestSupport.jwt("{\"sub\":\"student\"}"))).isNull();
  }

  @Test
  void rejectsMalformedTokens() {
    assertThat(CodexJwtClaims.residency(null)).isNull();
    assertThat(CodexJwtClaims.residency(" ")).isNull();
    assertThat(CodexJwtClaims.residency("only-one-segment")).isNull();
    assertThat(CodexJwtClaims.residency("header.!!!.signature")).isNull();
    assertThat(CodexJwtClaims.residency(CodexTestSupport.jwt("not-json"))).isNull();
  }

  @Test
  void ignoresClaimsThatAreNotText() {
    assertThat(CodexJwtClaims.residency(CodexTestSupport.jwt("{\"chatgpt_data_residency\":42}"))).isNull();
    assertThat(CodexJwtClaims.residency(CodexTestSupport.jwt("{\"chatgpt_data_residency\":\"  \"}"))).isNull();
  }
}
