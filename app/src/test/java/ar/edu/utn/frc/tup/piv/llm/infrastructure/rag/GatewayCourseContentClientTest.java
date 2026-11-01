package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

class GatewayCourseContentClientTest {
  private static final UUID ORG = UUID.randomUUID();
  private static WireMockServer wireMock;
  private ServiceTokenProvider tokens;
  private GatewayCourseContentClient client;

  @BeforeAll
  static void startServer() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
  }

  @AfterAll
  static void stopServer() {
    wireMock.stop();
  }

  @BeforeEach
  void setUp() {
    wireMock.resetAll();
    tokens = mock(ServiceTokenProvider.class);
    when(tokens.token(anyString(), any(), isNull(), eq(ORG))).thenReturn("svc-token");
    client = new GatewayCourseContentClient(RestClient.builder(), wireMock.baseUrl(), new OrganizationServiceToken(tokens), 1024);
  }

  @Test
  void downloadsTheBinaryWithTheServiceTokenAndCorrelation() {
    wireMock.stubFor(
        get(urlEqualTo("/api/courses/contents/c1/download"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/octet-stream")
                    .withBody(new byte[] {'%', 'P', 'D', 'F', '-'})));

    byte[] bytes = client.downloadDocument(ORG, "/api/courses/contents/c1/download", "tp", "req-1");

    verify(tokens).token(eq("course-service"), any(), isNull(), eq(ORG));
    assertThat(bytes).startsWith('%', 'P', 'D', 'F', '-');
    wireMock.verify(
        getRequestedFor(urlEqualTo("/api/courses/contents/c1/download"))
            .withHeader("Authorization", equalTo("Bearer svc-token"))
            .withHeader("X-Request-Id", equalTo("req-1"))
            .withHeader("traceparent", equalTo("tp")));
  }

  @Test
  void refusesMissingOrganizationBeforeCallingCourses() {
    assertThatThrownBy(() -> client.downloadDocument(null, "/api/courses/contents/c1/download", null, null))
        .isInstanceOf(RuntimeException.class);
    verifyNoInteractions(tokens);
    wireMock.verify(0, getRequestedFor(urlMatching(".*")));
  }

  @Test
  void downloadsTheTranscript() {
    wireMock.stubFor(
        get(urlEqualTo("/api/courses/contents/c1/transcript"))
            .willReturn(aResponse().withStatus(200).withBody("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHola")));

    assertThat(client.downloadTranscript(ORG, "/api/courses/contents/c1/transcript", null, "req-2"))
        .contains("WEBVTT");
    verify(tokens).token(eq("course-service"), any(), isNull(), eq(ORG));
    wireMock.verify(getRequestedFor(urlEqualTo("/api/courses/contents/c1/transcript"))
        .withHeader("Authorization", equalTo("Bearer svc-token")));
  }

  @Test
  void doesNotFollowRedirectsWithTheToken() {
    wireMock.stubFor(get(urlEqualTo("/api/courses/redirect"))
        .willReturn(aResponse().withStatus(302).withHeader("Location", wireMock.baseUrl() + "/escaped")));
    assertThatThrownBy(() -> client.downloadDocument(ORG, "/api/courses/redirect", null, null))
        .isInstanceOf(CourseContentException.class);
    wireMock.verify(0, getRequestedFor(urlEqualTo("/escaped")));
  }

  @Test
  void a404IsAPermanentFailure() {
    wireMock
        .stubFor(
            get(urlEqualTo("/api/courses/contents/missing/download"))
                .willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(
            () ->
                client.downloadDocument(ORG, "/api/courses/contents/missing/download", null, "req-3"))
        .isInstanceOfSatisfying(
            CourseContentException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(404));
  }

  @Test
  void anAbsoluteUrlWouldLeakTheServiceTokenAndIsRejectedBeforeAnyRequest() {
    assertThatThrownBy(
            () ->
                client.downloadDocument(ORG,
                    "http://169.254.169.254/latest/meta-data/", "tp", "req-5"))
        .isInstanceOfSatisfying(
            CourseContentException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(400));

    assertThatThrownBy(
            () ->
                client.downloadTranscript(ORG, "http://otro-host/api/x", null, "req-6"))
        .isInstanceOfSatisfying(
            CourseContentException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(400));

    // Nada salió hacia un host ajeno: el prefijo interno es lo unico observado.
    wireMock.verify(0, getRequestedFor(urlMatching(".*")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "//otro-host/api/x",
        "/api/../../etc/passwd",
        "/api/x\\..\\..\\y",
        "/api/%2e%2e/admin/x"
      })
  void rejectsPathsThatAreNotStrictlyRelative(String path) {
    assertThatThrownBy(() -> client.downloadDocument(ORG, path, null, "req-7"))
        .isInstanceOfSatisfying(
            CourseContentException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(400));
  }

  @Test
  void aRelativePathOutsideTheContentPrefixWouldLeakTheServiceTokenAndIsRejected() {
    assertThatThrownBy(() -> client.downloadDocument(ORG, "/api/identities/usuarios", null, "req-8"))
        .isInstanceOfSatisfying(
            CourseContentException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(400));

    wireMock.verify(0, getRequestedFor(urlMatching(".*")));
  }

  @Test
  void aBodyLargerThanTheCapIsRejected() {
    byte[] big = new byte[2048];
    wireMock
        .stubFor(
            get(urlEqualTo("/api/courses/contents/big/download"))
                .willReturn(aResponse().withStatus(200).withBody(big)));

    assertThatThrownBy(() -> client.downloadDocument(ORG, "/api/courses/contents/big/download", null, "req-4"))
        .isInstanceOfSatisfying(
            CourseContentException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(413));
  }
}
