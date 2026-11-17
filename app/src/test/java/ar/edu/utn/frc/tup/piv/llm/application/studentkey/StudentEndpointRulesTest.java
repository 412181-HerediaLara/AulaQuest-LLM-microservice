package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StudentEndpointRulesTest {
  @ParameterizedTest
  @ValueSource(strings = {
      "https://api.openai.com/v1", "https://api.groq.com/openai/v1", "https://openrouter.ai/api/v1",
      "https://llm.example.com:8443/v1", "https://8.8.8.8/v1"})
  void aPublicHttpsUrlIsAcceptable(String url) {
    assertThat(StudentEndpointRules.acceptable(url, false)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "http://api.openai.com/v1", "ftp://api.openai.com/v1", "https://localhost/v1", "https://app.localhost/v1",
      "https://printer.local/v1", "https://metadata.internal/v1", "https://127.0.0.1/v1", "https://127.1/v1",
      "https://2130706433/v1", "https://0x7f000001/v1", "https://10.0.0.1/v1", "https://172.16.5.4/v1",
      "https://192.168.1.1/v1", "https://169.254.169.254/latest", "https://100.64.0.1/v1", "https://0.0.0.0/v1",
      "https://[::1]/v1", "https://[fd00::1]/v1", "https://[fe80::1]/v1", "https://[::ffff:127.0.0.1]/v1",
      "https://user:pass@api.openai.com/v1", "https://api.openai.com/v1?key=1", "https://api.openai.com/v1#x",
      "not a url", "", "/relative/path"})
  void anUnsafeOrInternalUrlIsNeverAcceptable(String url) {
    assertThat(StudentEndpointRules.acceptable(url, false)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://localhost:8089/v1", "https://10.0.0.1/v1", "http://127.0.0.1:9000/v1"})
  void theDevelopmentPropertyAdmitsPlainHttpAndInternalHosts(String url) {
    assertThat(StudentEndpointRules.acceptable(url, true)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"ftp://api.example.com/v1", "https://user:pass@api.example.com/v1", "not a url"})
  void theDevelopmentPropertyDoesNotRelaxTheShapeOfTheUrl(String url) {
    assertThat(StudentEndpointRules.acceptable(url, true)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"api.groq.com", "8.8.8.8"})
  void aPublicHostIsPublic(String host) {
    assertThat(StudentEndpointRules.publicHost(host)).isTrue();
  }
}
