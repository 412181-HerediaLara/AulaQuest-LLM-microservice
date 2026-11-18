package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import org.junit.jupiter.api.Test;

class ChatGptCodexFailureMapperTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void unauthorizedAndForbiddenAreAccessDenied() {
    for (int status : new int[] {401, 403}) {
      ProviderException error = ChatGptCodexFailureMapper.http(status, "{\"error\":\"token rejected\"}");

      assertThat(error.code()).isEqualTo("PROVIDER_AUTHENTICATION_FAILED");
      assertThat(error.category()).isEqualTo(ProviderFailureCategory.ACCESS_DENIED);
      assertThat(error.metadata().httpStatus()).isEqualTo(status);
      assertThat(error.getMessage()).doesNotContain("token rejected");
    }
  }

  @Test
  void capacityRejectionsAreQuota() {
    for (int status : new int[] {429, 400}) {
      ProviderException error = ChatGptCodexFailureMapper.http(status,
          "{\"error\":{\"message\":\"usage limit reached\"}}");

      assertThat(error.code()).isEqualTo("PROVIDER_HTTP_429");
      assertThat(error.category()).isEqualTo(ProviderFailureCategory.CAPACITY_LIMITED);
    }
  }

  @Test
  void anUnsupportedModelIsACConfigurationFailure() {
    ProviderException error = ChatGptCodexFailureMapper.http(400,
        "{\"error\":{\"message\":\"model is not supported when using Codex with a ChatGPT account\"}}");

    assertThat(error.code()).isEqualTo("MODEL_NOT_SUPPORTED");
    assertThat(error.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
  }

  @Test
  void otherClientAndServerFailuresKeepTheirHttpCategory() {
    ProviderException badRequest = ChatGptCodexFailureMapper.http(400, "{}");
    ProviderException serverError = ChatGptCodexFailureMapper.http(500, "{}");

    assertThat(badRequest.category()).isEqualTo(ProviderFailureCategory.INVALID_REQUEST);
    assertThat(serverError.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
    assertThat(ChatGptCodexFailureMapper.http(503, null).code()).isEqualTo("PROVIDER_HTTP_503");
  }

  @Test
  void aStreamFailureKeepsItsCategoryWithoutProviderText() {
    var usage = JSON.createObjectNode().put("code", "usage_limit_reached").put("message", "detail");
    var server = JSON.createObjectNode().put("code", "server_error").put("message", "detail");

    ProviderException quota = ChatGptCodexFailureMapper.streamFailure(usage);
    ProviderException other = ChatGptCodexFailureMapper.streamFailure(server);

    assertThat(quota.category()).isEqualTo(ProviderFailureCategory.CAPACITY_LIMITED);
    assertThat(other.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
    assertThat(other.getMessage()).doesNotContain("detail");
  }

  @Test
  void normalizeKeepsAnSpiFailure() {
    ProviderException original = ChatGptCodexFailureMapper.http(500, "");

    assertThat(ChatGptCodexFailureMapper.normalize(original)).isSameAs(original);
  }

  @Test
  void normalizeClassifiesTransportCauses() {
    ProviderException timeout = ChatGptCodexFailureMapper.normalize(new HttpTimeoutException("late"));
    ProviderException connection = ChatGptCodexFailureMapper.normalize(new ConnectException("down"));

    assertThat(timeout.category()).isEqualTo(ProviderFailureCategory.TIMEOUT);
    assertThat(connection.category()).isEqualTo(ProviderFailureCategory.TRANSPORT_FAILURE);
  }
}
