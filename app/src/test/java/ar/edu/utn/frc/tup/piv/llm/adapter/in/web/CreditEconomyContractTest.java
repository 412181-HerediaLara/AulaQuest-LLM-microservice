package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BudgetCreditResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditEconomyResponses;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.yaml.snakeyaml.Yaml;

class CreditEconomyContractTest {
  @Test
  void canonicalUrlsAndHumanSecurityMatchTheControllers() throws Exception {
    Path root = Path.of("..").toAbsolutePath().normalize();
    var mapper = new ObjectMapper();
    var main = mapper.valueToTree(new Yaml().load(Files.readString(root.resolve("docs/contracts/llm-service.openapi.yaml"))));
    var own = mapper.readTree(root.resolve("docs/contracts/credit-economy.openapi.json").toFile());
    assertThat(main.path("servers").get(0).path("url").asText()).isEqualTo("/api/llm");
    own.path("paths").fields().forEachRemaining(path -> {
      assertThat(main.path("paths").has(path.getKey().substring("/api/llm".length()))).isTrue();
      path.getValue().forEach(operation -> assertThat(operation.path("security").get(0).has("gatewayUser")).isTrue());
    });
    assertThat(own.path("components").path("securitySchemes").has("gatewayUser")).isTrue();
  }

  @Test
  void publishedHistoryAcceptsPurchasedOriginWithoutRemovingLegacyOriginsOrInventingHumanActors() throws Exception {
    var root = Path.of("..").toAbsolutePath().normalize();
    var document = new Yaml().load(Files.readString(root.resolve("docs/contracts/llm-service.openapi.yaml")));
    var sourceSchema = new ObjectMapper().valueToTree(document)
        .path("components").path("schemas").path("AiBudgetCredit").path("properties").path("source").path("enum");
    var origins = StreamSupport.stream(sourceSchema.spliterator(), false).map(com.fasterxml.jackson.databind.JsonNode::asText).toList();
    var response = new BudgetCreditResponse(UUID.randomUUID(), "MARKET_PURCHASE",
        new BudgetCreditResponse.Amounts("0.05000000", "0.15000000"),
        new BudgetCreditResponse.Actor(null, "verified-internal-fixture"), "Compra respaldada", null);
    var json = new ObjectMapper().valueToTree(response);
    assertThat(origins).contains("ADMIN_POOL", "PROFESSOR_ASSIGNMENT", "AUTO_INITIAL", "ADMIN_TOP_UP", "PROFESSOR_TOP_UP",
        json.path("source").asText());
    assertThat(json.path("actor_id").isNull()).isTrue();
    assertThat(json.path("actor_service").asText()).isEqualTo("verified-internal-fixture");
  }

  @Test
  void ownDtoFieldsMatchPublishedSchemasWithoutCredentialSecrets() throws Exception {
    Path root = Path.of("..").toAbsolutePath().normalize();
    var schemas = new ObjectMapper().readTree(root.resolve("docs/contracts/credit-economy.openapi.json").toFile())
        .path("components").path("schemas");
    var mapper = new ObjectMapper();
    for (Class<?> type : List.of(CreditFundingController.class, CreditEconomyResponses.class, MarketPoolController.class,
        MarketPoolDtos.class)) {
      for (Class<?> dto : type.getDeclaredClasses()) {
        if (!dto.isRecord()) {
          continue;
        }
        var fields = StreamSupport.stream(java.util.Spliterators.spliteratorUnknownSize(
            schemas.path(dto.getSimpleName()).path("properties").fieldNames(), 0), false).toList();
        assertThat(fields).as(dto.getSimpleName()).containsExactlyInAnyOrderElementsOf(
            wireNames(dto, mapper));
        if (type == CreditEconomyResponses.class) {
          assertThat(fields).doesNotContain("credential", "secret", "fingerprint", "evidence", "vault");
        }
      }
    }
    assertThat(Files.readString(root.resolve("docs/contracts/llm-service.openapi.yaml")))
        .contains("credit-economy.openapi.json#/paths/");
  }

  private static List<String> wireNames(Class<?> type, ObjectMapper mapper) {
    var names = new ArrayList<String>();
    for (var property : mapper.getSerializationConfig().introspect(mapper.constructType(type)).findProperties()) {
      var member = property.getPrimaryMember();
      var unwrapped = member == null ? null : member.getAnnotation(JsonUnwrapped.class);
      if (unwrapped != null && unwrapped.enabled()) {
        names.addAll(wireNames(property.getPrimaryType().getRawClass(), mapper));
      } else {
        names.add(property.getName());
      }
    }
    return List.copyOf(names);
  }

  @Test
  void newRoutesRequireExplicitRolloutAndAreDisabledByDefault() {
    for (Class<?> type : List.of(CreditFundingController.class, CreditEconomyController.class)) {
      var condition = type.getAnnotation(ConditionalOnProperty.class);
      assertThat(condition.name()).containsExactly("llm.credits.http-enabled");
      assertThat(condition.matchIfMissing()).isFalse();
      assertThat(condition.havingValue()).isEqualTo("true");
    }
    // The teacher's pool command belongs to the B8 rollout, not to the v2 funding rollout.
    var market = MarketPoolController.class.getAnnotation(ConditionalOnProperty.class);
    assertThat(market.name()).containsExactly("llm.credits.market.enabled");
    assertThat(market.matchIfMissing()).isFalse();
    assertThat(market.havingValue()).isEqualTo("true");
  }
}
