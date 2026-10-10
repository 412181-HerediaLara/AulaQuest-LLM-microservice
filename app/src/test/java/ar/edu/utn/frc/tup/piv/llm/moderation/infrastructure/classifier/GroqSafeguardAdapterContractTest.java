package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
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

/** MOD-H11: el safeguard cumple el contrato común (decide por categoría; score binario). */
class GroqSafeguardAdapterContractTest extends ModerationClassifierContract {

  private static final String CLEAN = answer("{\\\"violation\\\":0,\\\"category\\\":\\\"none\\\"}");
  private static final String THREAT = answer("{\\\"violation\\\":1,\\\"category\\\":\\\"threat\\\"}");

  private final List<WireMockServer> servers = new ArrayList<>();

  @AfterEach
  void tearDown() {
    servers.forEach(WireMockServer::stop);
    servers.clear();
  }

  private static String answer(String contentJson) {
    return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + contentJson + "\"}}]}";
  }

  @Override
  protected ModerationClassifierPort classifierAnswering(Scenario scenario) {
    WireMockServer server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    servers.add(server);
    server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody(scenario == Scenario.THREAT ? THREAT : CLEAN)));
    return new GroqSafeguardAdapter(
        "http://127.0.0.1:" + server.port(), "test-groq-key", "openai/gpt-oss-safeguard-20b", 2000);
  }

  @Override
  protected SeverityClassifier policy() {
    return new SeverityClassifier(
        Map.of(),
        Map.of(GroqSafeguardAdapter.PROVIDER, Map.of("THREAT", ModerationSeverity.ALTA)));
  }
}
