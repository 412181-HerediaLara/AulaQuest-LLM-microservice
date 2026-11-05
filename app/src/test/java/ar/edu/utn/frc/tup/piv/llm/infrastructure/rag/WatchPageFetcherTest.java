package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

class WatchPageFetcherTest {
  private static final String PATH = "/watch";
  private static final int LIMIT = 64;
  private static WireMockServer wireMock;
  private WatchPageFetcher fetcher;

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
    RestClient client = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build();
    fetcher = new WatchPageFetcher(client, 2, OutboundUrlGuard.DestinationPolicy.ANY, LIMIT);
  }

  private String url() {
    return wireMock.baseUrl() + PATH;
  }

  @Test
  void returnsABodyWithinTheLimit() {
    wireMock.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("ok")));

    assertThat(fetcher.fetch(url(), "ua")).isEqualTo("ok");
  }

  @Test
  void truncatesABodyAboveTheLimitInsteadOfLoadingItAll() {
    wireMock.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("x".repeat(LIMIT * 4))));

    assertThat(fetcher.fetch(url(), "ua")).hasSize(LIMIT);
  }

  @Test
  void followsARedirectToTheFinalPage() {
    wireMock.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "/m")));
    wireMock.stubFor(get(urlPathEqualTo("/m")).willReturn(aResponse().withStatus(200).withBody("movil")));

    assertThat(fetcher.fetch(url(), "ua")).isEqualTo("movil");
  }

  @Test
  void aRedirectWithoutLocationYieldsNull() {
    wireMock.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(302)));

    assertThat(fetcher.fetch(url(), "ua")).isNull();
  }

  @Test
  void aClientErrorYieldsNoBody() {
    wireMock.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(404).withBody("no")));

    assertThat(fetcher.fetch(url(), "ua")).isNull();
  }

  @Test
  void aServerErrorYieldsNoBody() {
    wireMock.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(500)));

    assertThat(fetcher.fetch(url(), "ua")).isNull();
  }

  @Test
  void aNetworkFailureIsPropagated() {
    wireMock.stubFor(get(urlPathEqualTo(PATH)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

    assertThatThrownBy(() -> fetcher.fetch(url(), "ua"))
        .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
  }

  @Test
  void stopsAfterTooManyRedirects() {
    wireMock.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(302).withHeader("Location", PATH)));

    assertThat(fetcher.fetch(url(), "ua")).isNull();
  }
}
