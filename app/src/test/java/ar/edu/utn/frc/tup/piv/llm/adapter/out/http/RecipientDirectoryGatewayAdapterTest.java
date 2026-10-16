package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import java.lang.reflect.Constructor;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class RecipientDirectoryGatewayAdapterTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID SUBJECT = UUID.randomUUID();
  private static final UUID FIRST = UUID.randomUUID();
  private static final UUID SECOND = UUID.randomUUID();
  private static final String PATH = "/api/users/recipients";
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final Correlation CORRELATION = new Correlation("req-1", TRACEPARENT);

  private static Object directoryResponse(List<UUID> recipients) throws Exception {
    Class<?> type =
        Class.forName(
            "ar.edu.utn.frc.tup.piv.llm.adapter.out.http.RecipientDirectoryGatewayAdapter$RecipientDirectoryResponse");
    Constructor<?> constructor = type.getDeclaredConstructor(List.class);
    constructor.setAccessible(true);
    return constructor.newInstance(recipients);
  }

  private static Chain chain(String path) {
    return chain(path, "service-token");
  }

  private static Chain chain(String path, String serviceToken) {
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
    RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.requestFactory(any())).thenReturn(builder);
    when(builder.build()).thenReturn(client);
    when(client.get()).thenReturn(uriSpec);
    when(uriSpec.uri(any(URI.class))).thenReturn(headersSpec);
    when(headersSpec.headers(any())).thenReturn(headersSpec);
    when(headersSpec.accept(any(MediaType.class))).thenReturn(headersSpec);
    when(headersSpec.retrieve()).thenReturn(responseSpec);
    return new Chain(
        new RecipientDirectoryGatewayAdapter(builder, "http://gateway", serviceToken, path, 2000),
        client,
        uriSpec,
        headersSpec,
        responseSpec);
  }

  private record Chain(
      RecipientDirectoryGatewayAdapter adapter,
      RestClient client,
      RestClient.RequestHeadersUriSpec<?> uriSpec,
      RestClient.RequestHeadersSpec<?> headersSpec,
      RestClient.ResponseSpec responseSpec) { }

  @Test
  void resolveReturnsRecipientsAndPropagatesCorrelation() throws Exception {
    Chain chain = chain(PATH);
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> directoryResponse(List.of(FIRST, SECOND)));

    List<UUID> recipients = chain.adapter().resolve(COURSE, Role.TEACHER, SUBJECT, CORRELATION);

    assertThat(recipients).containsExactly(FIRST, SECOND);
    assertThat(capturedQuery(chain))
        .contains("courseCohortId=" + COURSE)
        .contains("role=TEACHER")
        .contains("subjectId=" + SUBJECT);
    assertCorrelation(chain);
  }

  @Test
  void resolveOmitsTheSubjectWhenItIsUnknown() throws Exception {
    Chain chain = chain(PATH);
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> directoryResponse(List.of(FIRST)));

    chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION);

    assertThat(capturedQuery(chain)).contains("role=ADMIN").doesNotContain("subjectId");
  }

  @Test
  void resolveReturnsEmptyWhenTheDirectoryHasNoRecipients() throws Exception {
    Chain chain = chain(PATH);
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> directoryResponse(null));

    assertThat(chain.adapter().resolve(COURSE, Role.CLONE_AUTHOR, SUBJECT, CORRELATION)).isEmpty();
  }

  @Test
  void resolveRejectsMissingArgumentsAsPermanent() {
    Chain chain = chain(PATH);

    assertPermanent(
        "RECIPIENT_DIRECTORY_QUERY_INVALID",
        () -> chain.adapter().resolve(null, Role.ADMIN, null, CORRELATION));
    assertPermanent(
        "RECIPIENT_DIRECTORY_QUERY_INVALID",
        () -> chain.adapter().resolve(COURSE, null, null, CORRELATION));
    assertPermanent(
        "RECIPIENT_DIRECTORY_QUERY_INVALID",
        () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, null));
  }

  @Test
  void resolveFailsExplicitlyWhenThePathIsNotConfigured() {
    Chain chain = chain("   ");

    assertPermanent(
        "RECIPIENT_DIRECTORY_NOT_CONFIGURED",
        () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
    verifyNoInteractions(chain.client());
  }

  @Test
  void resolveFailsExplicitlyWhenTheServiceTokenIsNotConfigured() {
    Chain chain = chain(PATH, "   ");

    assertPermanent(
        "RECIPIENT_DIRECTORY_TOKEN_NOT_CONFIGURED",
        () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
    verifyNoInteractions(chain.client());
  }

  @Test
  void resolveMaps4xxToPermanent() {
    Chain chain = chain(PATH);
    doThrow(responseException(403, "Forbidden")).when(chain.responseSpec()).body(any(Class.class));

    assertPermanent(
        "RECIPIENT_DIRECTORY_FORBIDDEN",
        () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
  }

  @Test
  void resolveTreatsTimeoutAndRateLimitAsTransient() {
    for (int status : List.of(408, 429)) {
      Chain chain = chain(PATH);
      doThrow(responseException(status, "Temporary"))
          .when(chain.responseSpec()).body(any(Class.class));

      org.assertj.core.api.Assertions.assertThatThrownBy(
          () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION))
          .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException.class);
    }
  }

  @Test
  void resolveMapsANullRecipientToPermanent() throws Exception {
    Chain chain = chain(PATH);
    List<UUID> withNull = new ArrayList<>();
    withNull.add(FIRST);
    withNull.add(null);
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> directoryResponse(withNull));

    assertPermanent(
        "RECIPIENT_DIRECTORY_RECIPIENT_INVALID",
        () -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
  }

  @Test
  void resolveMaps5xxToTransient() {
    Chain chain = chain(PATH);
    doThrow(responseException(503, "Service Unavailable"))
        .when(chain.responseSpec())
        .body(any(Class.class));

    assertTransient(() -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
  }

  @Test
  void resolveMapsTimeoutsToTransient() {
    Chain chain = chain(PATH);
    doThrow(new ResourceAccessException("read timed out"))
        .when(chain.responseSpec())
        .body(any(Class.class));

    assertTransient(() -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
  }

  @Test
  void resolveMapsAnEmptyBodyToTransient() {
    Chain chain = chain(PATH);
    when(chain.responseSpec().body(any(Class.class))).thenReturn(null);

    assertTransient(() -> chain.adapter().resolve(COURSE, Role.ADMIN, null, CORRELATION));
  }

  private static String capturedQuery(Chain chain) {
    ArgumentCaptor<URI> captor = ArgumentCaptor.forClass(URI.class);
    verify(chain.uriSpec()).uri(captor.capture());
    return captor.getValue().getQuery();
  }

  private static void assertCorrelation(Chain chain) {
    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer service-token");
    assertThat(sent.getFirst("X-Request-Id")).isEqualTo("req-1");
    assertThat(sent.getFirst("traceparent")).isEqualTo(TRACEPARENT);
  }

  private static RestClientResponseException responseException(int status, String reason) {
    return new RestClientResponseException(
        reason, status, reason, new HttpHeaders(), new byte[0], StandardCharsets.UTF_8);
  }

  private static void assertPermanent(
      String reason, org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            PermanentNotificationException.class,
            exception -> assertThat(exception.reason()).isEqualTo(reason));
  }

  private static void assertTransient(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            TransientNotificationException.class,
            exception -> assertThat(exception.reason()).isEqualTo("RECIPIENT_DIRECTORY_UNAVAILABLE"));
  }
}
