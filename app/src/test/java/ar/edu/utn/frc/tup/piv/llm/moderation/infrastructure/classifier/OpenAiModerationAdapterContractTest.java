package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

/** MOD-H11: omni-moderation cumple el contrato común (decide por score y umbrales). */
class OpenAiModerationAdapterContractTest extends ModerationClassifierContract {

  private static final String CLEAN = "{\"results\":[{\"flagged\":false}]}";
  private static final String THREAT =
      "{\"results\":[{\"flagged\":true,\"categories\":{\"harassment/threatening\":true},"
          + "\"category_scores\":{\"harassment/threatening\":0.95}}]}";

  private final List<WireMockServer> servers = new ArrayList<>();

  @AfterEach
  void tearDown() {
    servers.forEach(WireMockServer::stop);
    servers.clear();
  }

  @Override
  protected ModerationClassifierPort classifierAnswering(Scenario scenario) {
    WireMockServer server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    servers.add(server);
    server.stubFor(post(urlEqualTo("/v1/moderations")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody(scenario == Scenario.THREAT ? THREAT : CLEAN)));
    return new OpenAiModerationAdapter(
        "http://127.0.0.1:" + server.port(), "test-omni-key", "omni-moderation-latest", 2000);
  }

  @Override
  protected SeverityClassifier policy() {
    return new SeverityClassifier(
        Map.of(OpenAiModerationAdapter.PROVIDER, new SeverityThresholds(0.50, 0.85)));
  }
}
