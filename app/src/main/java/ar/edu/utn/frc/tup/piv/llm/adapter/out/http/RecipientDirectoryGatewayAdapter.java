package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/** Resolves notification recipients through the platform Gateway.
 * <p>The endpoint is an assumed, configurable contract: a missing path fails
 * explicitly instead of falling back to a local directory. 4xx responses and a
 * null recipient are permanent failures (no retry); timeouts or 5xx responses
 * are transient and retryable without a cap.
 */
@Component
public final class RecipientDirectoryGatewayAdapter implements RecipientDirectoryPort {
  /** HTTP status returned when the directory request times out. */
  private static final int REQUEST_TIMEOUT_STATUS = 408;
  /** HTTP status returned when the directory rate limit is reached. */
  private static final int TOO_MANY_REQUESTS_STATUS = 429;
  /** Correlation header carrying the request identifier. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Correlation header carrying the W3C trace context. */
  private static final String TRACEPARENT_HEADER = "traceparent";

  /** Gateway HTTP client for the recipient directory. */
  private final RestClient client;
  /** Service token used for machine-to-machine authentication. */
  private final String serviceToken;
  /** Configurable directory path; blank means the platform contract is missing. */
  private final String recipientsPath;

  /** Creates the adapter with gateway routing and a configurable endpoint.
   * @param builder RestClient builder
   * @param baseUrl gateway base URL
   * @param serviceTokenValue machine-to-machine token
   * @param recipientsPathValue configurable directory path
   * @param timeoutMsValue connect and read timeout in milliseconds */
  public RecipientDirectoryGatewayAdapter(
      RestClient.Builder builder,
      @Value("${llm.users.base-url:http://api-gateway}") String baseUrl,
      @Value("${llm.notifications.recipients-service-token:}") String serviceTokenValue,
      @Value("${llm.notifications.recipients-path:}") String recipientsPathValue,
      @Value("${llm.notifications.recipients-timeout-ms:2000}") long timeoutMsValue) {
    this.serviceToken = serviceTokenValue;
    this.recipientsPath = recipientsPathValue;
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(Duration.ofMillis(timeoutMsValue));
    requestFactory.setReadTimeout(Duration.ofMillis(timeoutMsValue));
    this.client = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> resolve(UUID courseCohortId, Role role, UUID subjectId, Correlation correlation) {
    validateResolveArguments(courseCohortId, role, correlation);
    if (recipientsPath == null || recipientsPath.isBlank()) {
      throw new PermanentNotificationException("RECIPIENT_DIRECTORY_NOT_CONFIGURED");
    }
    if (serviceToken == null || serviceToken.isBlank()) {
      throw new PermanentNotificationException("RECIPIENT_DIRECTORY_TOKEN_NOT_CONFIGURED");
    }
    URI uri = UriComponentsBuilder.fromPath(recipientsPath)
        .queryParam("courseCohortId", courseCohortId)
        .queryParam("role", role.name())
        .queryParamIfPresent("subjectId", Optional.ofNullable(subjectId))
        .build()
        .encode()
        .toUri();
    RecipientDirectoryResponse response;
    try {
      response = client.get()
          .uri(uri)
          .headers(headers -> propagate(headers, correlation))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .body(RecipientDirectoryResponse.class);
    } catch (RestClientResponseException exception) {
      if (exception.getStatusCode().value() == REQUEST_TIMEOUT_STATUS
          || exception.getStatusCode().value() == TOO_MANY_REQUESTS_STATUS) {
        throw new TransientNotificationException(
            "RECIPIENT_DIRECTORY_UNAVAILABLE", exception);
      }
      if (exception.getStatusCode().is4xxClientError()) {
        throw new PermanentNotificationException("RECIPIENT_DIRECTORY_FORBIDDEN", exception);
      }
      throw unavailable(exception);
    } catch (RuntimeException exception) {
      throw unavailable(exception);
    }
    if (response == null) {
      throw unavailable(new IllegalStateException("RECIPIENT_DIRECTORY_EMPTY_BODY"));
    }
    List<UUID> recipients = response.recipients();
    if (recipients == null) {
      return List.of();
    }
    if (recipients.stream().anyMatch(Objects::isNull)) {
      throw new PermanentNotificationException("RECIPIENT_DIRECTORY_RECIPIENT_INVALID");
    }
    return List.copyOf(recipients);
  }

  private static void validateResolveArguments(
      UUID courseCohortId, Role role, Correlation correlation) {
    if (courseCohortId == null || role == null || correlation == null) {
      throw new PermanentNotificationException("RECIPIENT_DIRECTORY_QUERY_INVALID");
    }
  }

  private TransientNotificationException unavailable(Exception exception) {
    return new TransientNotificationException("RECIPIENT_DIRECTORY_UNAVAILABLE", exception);
  }

  private void propagate(MultiValueMap<String, String> headers, Correlation correlation) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken);
    headers.set(REQUEST_ID_HEADER, correlation.requestId());
    headers.set(TRACEPARENT_HEADER, correlation.traceparent());
  }

  /** Assumed directory response contract: a list of opaque recipient identifiers.
   * @param recipients resolved recipient identifiers */
  private record RecipientDirectoryResponse(List<UUID> recipients) { }
}
