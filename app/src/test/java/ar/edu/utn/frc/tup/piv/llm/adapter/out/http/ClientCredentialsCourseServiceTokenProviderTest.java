package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.ClientCredentialsCourseServiceTokenProvider.TokenRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.ClientCredentialsCourseServiceTokenProvider.TokenResponse;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class ClientCredentialsCourseServiceTokenProviderTest {

  @Test
  void doubleCheckedCacheFieldsAreVisibleAcrossThreads() throws Exception {
    assertThat(Modifier.isVolatile(ClientCredentialsCourseServiceTokenProvider.class
        .getDeclaredField("cachedToken").getModifiers())).isTrue();
    assertThat(Modifier.isVolatile(ClientCredentialsCourseServiceTokenProvider.class
        .getDeclaredField("expiresAt").getModifiers())).isTrue();
  }

  private static final String GATEWAY_BASE = "http://api-gateway:8080";
  private static final String TOKEN_PATH = "/api/users/public/auth/token";
  private static final String CLIENT_ID = "llm-service";
  private static final String CLIENT_SECRET = "super-secret-m2m";

  private record MockHttpChain(
      RestClient client,
      RestClient.Builder builder,
      RestClient.RequestBodyUriSpec uriSpec,
      RestClient.RequestBodySpec bodySpec,
      RestClient.ResponseSpec responseSpec
  ) { }

  @SuppressWarnings("rawtypes")
  private MockHttpChain setupMockHttp() {
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
    RestClient.RequestBodySpec bodySpec = mock(RestClient.RequestBodySpec.class);
    RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

    when(builder.clone()).thenReturn(builder);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.requestFactory(any())).thenReturn(builder);
    when(builder.build()).thenReturn(client);

    when(client.post()).thenReturn(uriSpec);
    when(uriSpec.uri(anyString())).thenReturn(bodySpec);
    when(bodySpec.contentType(any(MediaType.class))).thenReturn(bodySpec);
    when(bodySpec.accept(any(MediaType.class))).thenReturn(bodySpec);
    when(bodySpec.body(any(Object.class))).thenReturn(bodySpec);
    when(bodySpec.retrieve()).thenReturn(responseSpec);

    return new MockHttpChain(client, builder, uriSpec, bodySpec, responseSpec);
  }

  @Test
  void requestsTokenWithCorrectAudienceScopeAndCredentials() {
    MockHttpChain chain = setupMockHttp();
    TokenResponse tokenResp = new TokenResponse(
        null, "jwt-token-val", "Bearer", null, 60L
    );
    when(chain.responseSpec.body(TokenResponse.class)).thenReturn(tokenResp);

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    String token = provider.getAccessToken();

    assertThat(token).isEqualTo("jwt-token-val");

    ArgumentCaptor<TokenRequest> captor = ArgumentCaptor.forClass(TokenRequest.class);
    verify(chain.bodySpec).body(captor.capture());
    TokenRequest sent = captor.getValue();
    assertThat(sent.clientId()).isEqualTo(CLIENT_ID);
    assertThat(sent.clientSecret()).isEqualTo(CLIENT_SECRET);
    assertThat(sent.grantType()).isEqualTo("client_credentials");
    assertThat(sent.scope()).isEqualTo("course.enrollment.read");
    assertThat(sent.audience()).isEqualTo("course-service");
  }

  @Test
  void serializesTokenRequestInSnakeCaseAsUsersExpects() throws Exception {
    TokenRequest request = new TokenRequest(
        CLIENT_ID, CLIENT_SECRET, "client_credentials", "course.enrollment.read", "course-service");

    JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(request));

    assertThat(json.get("client_id").asText()).isEqualTo(CLIENT_ID);
    assertThat(json.get("client_secret").asText()).isEqualTo(CLIENT_SECRET);
    assertThat(json.get("grant_type").asText()).isEqualTo("client_credentials");
    assertThat(json.get("scope").asText()).isEqualTo("course.enrollment.read");
    assertThat(json.get("audience").asText()).isEqualTo("course-service");
    assertThat(json.has("clientId")).isFalse();
    assertThat(json.has("clientSecret")).isFalse();
    assertThat(json.has("grantType")).isFalse();
  }

  @Test
  void reusesCachedTokenUntilExpiryAndRenewsAfterExpiration() {
    MockHttpChain chain = setupMockHttp();
    TokenResponse firstResp = new TokenResponse(
        null, "first-token", "Bearer", null, 60L
    );
    TokenResponse secondResp = new TokenResponse(
        null, "second-token", "Bearer", null, 60L
    );
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(firstResp)
        .thenReturn(secondResp);

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    // Primera llamada: pide token
    String token1 = provider.getAccessToken();
    assertThat(token1).isEqualTo("first-token");

    // Segunda llamada a los 10 segundos (vigencia con buffer de 30s es 30s): no pide de nuevo
    clock.advanceSeconds(10);
    String token2 = provider.getAccessToken();
    assertThat(token2).isEqualTo("first-token");
    verify(chain.client, times(1)).post();

    // Tercera llamada a los 35 segundos (> 30s TTL efectivo): renueva
    clock.advanceSeconds(25);
    String token3 = provider.getAccessToken();
    assertThat(token3).isEqualTo("second-token");
    verify(chain.client, times(2)).post();
  }

  @Test
  void supportsSnakeCaseTokenResponse() {
    MockHttpChain chain = setupMockHttp();
    TokenResponse snakeResp = new TokenResponse(
        "snake-token", null, "Bearer", 120L, null
    );
    when(chain.responseSpec.body(TokenResponse.class)).thenReturn(snakeResp);

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThat(provider.getAccessToken()).isEqualTo("snake-token");
  }

  @Test
  void mapsUpstreamHttpFailureToControlled503() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenThrow(new RestClientResponseException(
            "Service Unavailable", 503, "Unavailable", new HttpHeaders(), new byte[0], StandardCharsets.UTF_8
        ));

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThatThrownBy(provider::getAccessToken)
        .isInstanceOfSatisfying(CodedException.class, ex -> {
          assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(ex.getMessage()).contains("Error de emisión de token M2M");
        });
  }

  @Test
  void mapsEmptyOrNullTokenResponseToControlled503() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class)).thenReturn(null);

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThatThrownBy(provider::getAccessToken)
        .isInstanceOfSatisfying(CodedException.class, ex -> {
          assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(ex.getMessage()).contains("Error de emisión de token M2M");
        });
  }

  @Test
  void mapsBlankTokenResponseToControlled503() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(new TokenResponse(null, "   ", "Bearer", 60L, null));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET,
        new MutableClock(Instant.parse("2026-10-10T12:00:00Z")));

    assertThatThrownBy(provider::getAccessToken)
        .isInstanceOfSatisfying(CodedException.class, ex -> {
          assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(ex.getMessage()).isEqualTo("Error de emisión de token M2M");
        });
  }

  @Test
  void usesDefaultExpiryWhenReportedExpiryIsZero() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(new TokenResponse(null, "short-token", "Bearer", 0L, null));
    var clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThat(provider.getAccessToken()).isEqualTo("short-token");
    clock.advanceSeconds(29);
    assertThat(provider.getAccessToken()).isEqualTo("short-token");
    verify(chain.client, times(1)).post();
  }

  @Test
  void enforcesMinimumEffectiveTtlForVeryShortLivedToken() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(new TokenResponse(null, "minimum-ttl-token", "Bearer", 1L, null));
    var clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThat(provider.getAccessToken()).isEqualTo("minimum-ttl-token");
    clock.advanceSeconds(4);
    assertThat(provider.getAccessToken()).isEqualTo("minimum-ttl-token");
    verify(chain.client, times(1)).post();
  }

  @Test
  void renewsTokenAtExactExpiryBoundary() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(new TokenResponse(null, "boundary-first", "Bearer", 60L, null))
        .thenReturn(new TokenResponse(null, "boundary-second", "Bearer", 60L, null));
    var clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThat(provider.getAccessToken()).isEqualTo("boundary-first");
    clock.advanceSeconds(30);
    assertThat(provider.getAccessToken()).isEqualTo("boundary-second");
    verify(chain.client, times(2)).post();
  }

  @Test
  void mapsUnexpectedRuntimeExceptionToControlled503() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenThrow(new RuntimeException("Connection timeout"));

    MutableClock clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    ClientCredentialsCourseServiceTokenProvider provider =
        ClientCredentialsCourseServiceTokenProvider.withClock(
            chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThatThrownBy(provider::getAccessToken)
        .isInstanceOfSatisfying(CodedException.class, ex -> {
          assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(ex.getMessage()).contains("Error de emisión de token M2M");
        });
  }

  @Test
  void requestsTheConfiguredScopeWhenOneIsGiven() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenReturn(new TokenResponse(null, "scoped-token", "Bearer", null, 60L));

    ClientCredentialsCourseServiceTokenProvider provider =
        new ClientCredentialsCourseServiceTokenProvider(
            chain.builder, GATEWAY_BASE, TOKEN_PATH, CLIENT_ID, CLIENT_SECRET, "course.content.read");

    assertThat(provider.getAccessToken()).isEqualTo("scoped-token");
    ArgumentCaptor<TokenRequest> captor = ArgumentCaptor.forClass(TokenRequest.class);
    verify(chain.bodySpec).body(captor.capture());
    assertThat(captor.getValue().scope()).isEqualTo("course.content.read");
    assertThat(captor.getValue().audience()).isEqualTo("course-service");
  }

  @Test
  void springConstructorCreatesValidInstance() {
    MockHttpChain chain = setupMockHttp();
    ClientCredentialsCourseServiceTokenProvider provider =
        new ClientCredentialsCourseServiceTokenProvider(
            chain.builder, GATEWAY_BASE, TOKEN_PATH, CLIENT_ID, CLIENT_SECRET);
    assertThat(provider).isNotNull();
  }

  @Test
  void aSlowTokenEndpointFailsWithinTheTokenTimeout() throws Exception {
    HttpServer slowUsers = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    // Users responde recién cuando el test termina: el único límite es el del cliente.
    CountDownLatch release = new CountDownLatch(1);
    slowUsers.createContext(TOKEN_PATH, exchange -> {
      try {
        release.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      byte[] body = "{\"access_token\":\"late\",\"expires_in\":60}".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
    slowUsers.start();
    try {
      ClientCredentialsCourseServiceTokenProvider provider =
          new ClientCredentialsCourseServiceTokenProvider(
              RestClient.builder(), "http://127.0.0.1:" + slowUsers.getAddress().getPort(),
              TOKEN_PATH, CLIENT_ID, CLIENT_SECRET);

      long start = System.nanoTime();
      assertThatThrownBy(provider::getAccessToken)
          .isInstanceOfSatisfying(CodedException.class,
              ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
      // Sin el límite esperaría los 10 s del servidor; el margen amplio tolera un CI cargado.
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(6));
    } finally {
      release.countDown();
      slowUsers.stop(0);
    }
  }

  @Test
  void afterAFailureItFailsFastUntilTheBackoffEnds() {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenThrow(new RuntimeException("Connection refused"))
        .thenReturn(new TokenResponse(null, "recovered-token", "Bearer", null, 60L));
    var clock = new MutableClock(Instant.parse("2026-10-10T12:00:00Z"));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET, clock);

    assertThatThrownBy(provider::getAccessToken).isInstanceOf(CodedException.class);
    clock.advanceSeconds(ClientCredentialsCourseServiceTokenProvider.FAILURE_BACKOFF.toSeconds() - 1);
    assertThatThrownBy(provider::getAccessToken)
        .isInstanceOfSatisfying(CodedException.class,
            ex -> {
              assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
              assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
              assertThat(ex.params())
                  .containsEntry("dependency", "identity")
                  .containsEntry("retryAfterSeconds", 1L);
            });
    verify(chain.client, times(1)).post();

    clock.advanceSeconds(1);
    assertThat(provider.getAccessToken()).isEqualTo("recovered-token");
    verify(chain.client, times(2)).post();
  }

  @Test
  void manyThreadsWithUsersDownMakeASingleTokenRequest() throws Exception {
    MockHttpChain chain = setupMockHttp();
    when(chain.responseSpec.body(TokenResponse.class))
        .thenThrow(new RuntimeException("Connection refused"));
    var provider = ClientCredentialsCourseServiceTokenProvider.withClock(
        chain.builder, GATEWAY_BASE, CLIENT_ID, CLIENT_SECRET,
        new MutableClock(Instant.parse("2026-10-10T12:00:00Z")));
    int threads = 16;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> calls = new ArrayList<>();
    try {
      for (int i = 0; i < threads; i++) {
        calls.add(pool.submit(() -> {
          start.await();
          return provider.getAccessToken();
        }));
      }
      start.countDown();
      for (Future<?> call : calls) {
        assertThatThrownBy(() -> call.get(5, TimeUnit.SECONDS))
            .hasCauseInstanceOf(CodedException.class);
      }
    } finally {
      pool.shutdownNow();
    }

    verify(chain.client, times(1)).post();
  }

  @Test
  void buildingTheProviderDoesNotChangeTheSharedBuilder() {
    RestClient.Builder shared = mock(RestClient.Builder.class);
    RestClient.Builder copy = mock(RestClient.Builder.class);
    when(shared.clone()).thenReturn(copy);
    when(copy.baseUrl(anyString())).thenReturn(copy);
    when(copy.requestFactory(any())).thenReturn(copy);
    when(copy.build()).thenReturn(mock(RestClient.class));

    new ClientCredentialsCourseServiceTokenProvider(
        shared, GATEWAY_BASE, TOKEN_PATH, CLIENT_ID, CLIENT_SECRET);

    verify(shared).clone();
    verify(shared, never()).requestFactory(any());
    verify(shared, never()).baseUrl(anyString());
  }

  private static class MutableClock extends Clock {
    private Instant current;

    MutableClock(Instant start) {
      this.current = start;
    }

    void advanceSeconds(long seconds) {
      this.current = this.current.plusSeconds(seconds);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return current;
    }
  }
}
