package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** El catálogo de códigos, el contrato OpenAPI y los códigos que el servicio emite coinciden. */
class LlmErrorCodeContractTest {
  private static final Path CONTRACT = Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");

  @Test
  void theOpenApiCodeEnumIsExactlyTheErrorCatalog() throws IOException {
    Set<String> catalog = new TreeSet<>();
    Arrays.stream(LlmErrorCode.values()).forEach(code -> catalog.add(code.code()));

    assertThat(openApiCodes()).containsExactlyInAnyOrderElementsOf(catalog);
  }

  @Test
  void everyCodeConstantTheServiceEmitsIsInTheCatalog() {
    List<String> emitted =
        Arrays.stream(CatalogCodes.class.getDeclaredFields())
            .filter(field -> Modifier.isPublic(field.getModifiers()) && field.getType() == String.class)
            .map(LlmErrorCodeContractTest::constantValue)
            .filter(value -> value.matches("[A-Z][A-Z0-9_]+"))
            .toList();

    assertThat(emitted).isNotEmpty().allSatisfy(code -> assertThat(LlmErrorCode.from(code)).isPresent());
  }

  private static String constantValue(Field field) {
    try {
      return (String) field.get(null);
    } catch (IllegalAccessException failure) {
      throw new IllegalStateException(failure);
    }
  }

  @SuppressWarnings("unchecked")
  private static Set<String> openApiCodes() throws IOException {
    Map<String, Object> doc;
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      doc = new Yaml().load(in);
    }
    Map<String, Object> components = (Map<String, Object>) doc.get("components");
    Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
    Map<String, Object> codes = (Map<String, Object>) schemas.get("LlmErrorCode");
    return new TreeSet<>((List<String>) codes.get("enum"));
  }
}
