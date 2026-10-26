package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OutboundUrlGuardTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/courses/contents/c1/download",
        "/api/courses/contents/c1/transcript",
        "/api/courses/contents/c-1/download?v=2"
      })
  void acceptsStrictRelativeGatewayPaths(String path) {
    assertThat(OutboundUrlGuard.requireGatewayRelativePath(path)).isEqualTo(path);
  }

  @Test
  void trimsTheRelativePath() {
    assertThat(OutboundUrlGuard.requireGatewayRelativePath("  /api/x  ")).isEqualTo("/api/x");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://otro-host/api/x",
        "https://otro-host/api/x",
        "file:///etc/passwd",
        "//otro-host/api/x",
        "/api/../../etc/passwd",
        "/api/..",
        "/api/x\\..\\..\\y",
        "/api/%2e%2e/admin/x",
        "/api/x%2Fy",
        "/api/%5Cadmin",
        "/api/courses/..;/x",
        "/api/courses/x;jsessionid=1",
        "api/x",
        "",
        "   "
      })
  void rejectsAnythingThatIsNotAStrictRelativePath(String path) {
    assertThatThrownBy(() -> OutboundUrlGuard.requireGatewayRelativePath(path))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsANullPath() {
    assertThatThrownBy(() -> OutboundUrlGuard.requireGatewayRelativePath(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://169.254.169.254/latest/meta-data/iam/security-credentials/",
        "http://127.0.0.1:8080/actuator/env",
        "http://localhost:8080/admin",
        "http://10.1.2.3/internal",
        "http://192.168.0.10/internal",
        "http://172.16.4.4/internal",
        "http://100.64.0.1/internal",
        "http://0.0.0.0/",
        "http://192.0.0.1/internal",
        "http://198.18.0.1/internal",
        "http://[fd00::1]/internal",
        "http://[fc00::1]/internal",
        "http://[64:ff9b::7f00:1]/internal",
        "http://[64:ff9b::a00:1]/internal",
        "file:///etc/passwd",
        "gopher://127.0.0.1:11211/",
        "http:///sin-host",
        "no-es-una-url"
      })
  void rejectsNonPublicOrNonHttpDestinations(String url) {
    assertThatThrownBy(() -> OutboundUrlGuard.requirePublicHttpUrl(url))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsAPublicHttpsUrl() {
    assertThat(OutboundUrlGuard.requirePublicHttpUrl("https://www.utn.edu.ar/material.pdf"))
        .hasToString("https://www.utn.edu.ar/material.pdf");
  }

  @Test
  void rejectsARelativePathThatCannotBeParsedAsAUri() {
    assertThatThrownBy(() -> OutboundUrlGuard.requireGatewayRelativePath("/api/x y"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no es una URI válida");
  }

  @Test
  void rejectsAHostThatDoesNotResolve() {
    assertThatThrownBy(
            () ->
                OutboundUrlGuard.requirePublicHttpUrl(
                    "http://host-inexistente-utn-fixture.invalid/x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no resuelve");
  }

  @Test
  void rejectionMessagesNeverEchoTheDestination() {
    assertThatThrownBy(() -> OutboundUrlGuard.requirePublicHttpUrl("http://127.0.0.1:9000/secreto"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("127.0.0.1")
        .hasMessageNotContaining("secreto");
  }

  @Test
  void resolvesAnAbsoluteLocation() {
    assertThat(
            OutboundUrlGuard.resolveNextHop(
                "https://a.example/x", "https://b.example/y"))
        .isEqualTo("https://b.example/y");
  }

  @Test
  void resolvesARelativeLocation() {
    assertThat(OutboundUrlGuard.resolveNextHop("https://a.example/x/y", "/z"))
        .isEqualTo("https://a.example/z");
  }

  @Test
  void rejectsAnUnresolvableLocation() {
    assertThatThrownBy(() -> OutboundUrlGuard.resolveNextHop("https://a.example/x", "ht tp:// roto"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308})
  void detectsEveryRedirectStatus(int status) {
    assertThat(OutboundUrlGuard.isRedirect(status)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 204, 304, 400, 403, 404, 500})
  void doesNotTreatNonRedirectsAsRedirects(int status) {
    assertThat(OutboundUrlGuard.isRedirect(status)).isFalse();
  }
}