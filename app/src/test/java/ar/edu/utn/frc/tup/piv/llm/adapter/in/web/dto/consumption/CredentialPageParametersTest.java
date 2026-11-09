package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CredentialPageParametersTest {

  @Test
  void nothingRequestedKeepsTheLegacyResponse() {
    assertThat(new CredentialPageParameters(null, null, null, null).requested()).isFalse();
  }

  @Test
  void anySingleParameterTurnsPagingOn() {
    assertThat(new CredentialPageParameters(0, null, null, null).requested()).isTrue();
    assertThat(new CredentialPageParameters(null, 10, null, null).requested()).isTrue();
    assertThat(new CredentialPageParameters(null, null, "groq", null).requested()).isTrue();
    assertThat(new CredentialPageParameters(null, null, null, "key-desc").requested()).isTrue();
  }
}
