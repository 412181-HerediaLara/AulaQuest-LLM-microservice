package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Smoke manual contra un proveedor real OpenAI-compatible. No termina en *Test ni *IT para que el
 * verify normal siga siendo determinista y sin Internet; CI lo ejecuta por nombre en un workflow
 * manual con secrets.
 */
class RealProviderSmoke extends AbstractIntegrationIT {
  private static final String PROVIDER_KEY = "openai-compatible";
  private static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);

  @Autowired ModelInvocationService models;
  @Autowired ProviderCredentialRepository credentials;

  @Test
  void groqOpenAiCompatibleDeploymentReturnsTutorResponseThroughTheGateway() {
    assumeTrue(enabled(), "LLM_REAL_PROVIDER_SMOKE no está habilitado");
    String apiKey = requiredEnv("LLM_REAL_PROVIDER_KEY");
    String modelId = requiredEnv("LLM_REAL_PROVIDER_MODEL");
    String baseUrl = envOrDefault("LLM_REAL_PROVIDER_BASE_URL", DEFAULT_BASE_URL);

    var encrypted = crypto.encrypt(json("""
        {"apiKey":"%s"}
        """, apiKey));
    var credential = credentials.create(
        new ProviderCredentialRepository.NewCredential(
            PROVIDER_KEY,
            "real-provider-smoke",
            Map.of("baseUrl", baseUrl),
            encrypted,
            "real-provider-smoke"),
        TEACHER);
    var model = new ModelDescriptor(modelId, modelId, "real-provider-smoke", CAPABILITIES,
        Map.of("smoke", "real-provider"));
    var deployment = credentials.createCandidate(credential.id(), model, 1);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor', ?, true, now()) on conflict (organization_id, function) do update set "
            + "model_deployment_id=excluded.model_deployment_id, enabled=true, updated_at=now()",
        deployment.id());

    var result = models.invoke(ModelFunction.TUTOR,
        "Respondé como tutor socrático. Usá solo datos sintéticos y no menciones datos personales.",
        "Tengo un ejercicio sintético de pruebas de borde. Dame una pista breve, sin resolverlo.",
        Duration.ofSeconds(30));

    assertThat(result.provider()).isEqualTo(PROVIDER_KEY);
    assertThat(result.model()).isEqualTo(modelId);
    assertThat(result.text()).isNotBlank();
  }

  private static boolean enabled() {
    return Boolean.parseBoolean(System.getenv("LLM_REAL_PROVIDER_SMOKE"));
  }

  private static String requiredEnv(String name) {
    String value = System.getenv(name);
    if (value == null || value.isBlank()) {
      fail(name + " es obligatoria para ejecutar el smoke real");
    }
    return value;
  }

  private static String envOrDefault(String name, String defaultValue) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? defaultValue : value;
  }

  private static String json(String template, String value) {
    return template.formatted(value.replace("\\", "\\\\").replace("\"", "\\\""));
  }
}
