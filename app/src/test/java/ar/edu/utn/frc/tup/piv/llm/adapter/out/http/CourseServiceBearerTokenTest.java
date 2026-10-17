package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import org.junit.jupiter.api.Test;

class CourseServiceBearerTokenTest {

  @Test
  void theStaticTokenWinsWhenConfigured() {
    CourseServiceTokenProvider provider = mock(CourseServiceTokenProvider.class);

    assertThat(new CourseServiceBearerToken("static", provider).value()).isEqualTo("static");
    verifyNoInteractions(provider);
  }

  @Test
  void aBlankOrMissingStaticTokenUsesTheRenewableOne() {
    CourseServiceTokenProvider provider = mock(CourseServiceTokenProvider.class);
    when(provider.getAccessToken()).thenReturn("renewable");

    assertThat(new CourseServiceBearerToken(" ", provider).value()).isEqualTo("renewable");
    assertThat(new CourseServiceBearerToken(null, provider).value()).isEqualTo("renewable");
  }

  @Test
  void withoutAnIssuerTheStaticValueIsKeptAsIs() {
    assertThat(new CourseServiceBearerToken("", null).value()).isEmpty();
  }
}
