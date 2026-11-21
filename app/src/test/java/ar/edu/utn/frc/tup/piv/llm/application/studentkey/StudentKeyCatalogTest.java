package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StudentKeyCatalogTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final String GROQ = "https://api.groq.com/openai/v1";

  private static StudentKeyCatalog catalog(String admitted, FakeByokModels models) {
    return new StudentKeyCatalog(admitted, "byok-v1", models, false, StudentKeySettingsFixtures.allOn());
  }

  @Test
  void ambiguousAndImproperReservedIdsAreNeverOffered() {
    var models = FakeByokModels.openAiAndGemini()
        .with("api-foo-bar-com", "openai-compatible", "https://api.foo-bar.com/v1", RetentionClass.UNKNOWN)
        .with("api-foo-bar-com", "openai-compatible", "https://api.foo.bar.com/v1", RetentionClass.UNKNOWN)
        .with("anthropic", "openai-compatible", "https://anthropic/v1", RetentionClass.UNKNOWN);
    assertThat(catalog("openai,gemini,anthropic,api-foo-bar-com", models).admittedIds(ORG))
        .containsExactly("openai", "gemini");
  }

  @Test
  void explicitConfigurationAdmitsOpenAiAndGeminiWithTheFixedOpenAiUrl() {
    var catalog = catalog("openai,gemini", FakeByokModels.openAiAndGemini());

    assertThat(catalog.admittedIds(ORG)).containsExactly("openai", "gemini");
    assertThat(catalog.consentVersion()).isEqualTo("byok-v1");
    var openai = catalog.require(ORG, "openai");
    assertThat(openai.providerKey()).isEqualTo("openai-compatible");
    assertThat(openai.configuration()).containsEntry("baseUrl", "https://api.openai.com/v1");
    assertThat(catalog.require(ORG, "gemini").providerKey()).isEqualTo("gemini");
  }

  @Test
  void theDefaultConfigurationIsEveryProviderTheAdminEnabledExceptGemini() throws Exception {
    var annotation = StudentKeyCatalog.class.getConstructors()[0].getParameters()[0]
        .getAnnotation(org.springframework.beans.factory.annotation.Value.class);
    assertThat(annotation.value()).isEqualTo("${llm.student-keys.admitted-providers:}");
    try (var stream = getClass().getResourceAsStream("/application.yml")) {
      assertThat(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
          .contains("LLM_STUDENT_KEYS_ADMITTED_PROVIDERS:}");
    }
    var models = FakeByokModels.openAiAndGemini()
        .with("anthropic", "anthropic", null, RetentionClass.UNKNOWN)
        .with("api-groq-com", "openai-compatible", GROQ, RetentionClass.UNKNOWN);

    var catalog = catalog("", models);

    assertThat(catalog.admittedIds(ORG)).containsExactly("openai", "anthropic", "api-groq-com");
    assertThat(catalog.find(ORG, "gemini")).isEmpty();
  }

  @Test
  void aConfiguredListIsAnExactAllowlist() {
    var models = FakeByokModels.openAiAndGemini().with("api-groq-com", "openai-compatible", GROQ,
        RetentionClass.UNKNOWN);

    assertThat(catalog("api-groq-com", models).admittedIds(ORG)).containsExactly("api-groq-com");
    assertThat(catalog("gemini", models).admittedIds(ORG)).containsExactly("gemini");
    assertThat(catalog(" OpenAI , gemini ", models).admittedIds(ORG)).containsExactly("openai", "gemini");
  }

  @Test
  void aProviderWithoutAnyModelTheAdminMarkedIsNotOffered() {
    var unmarked = new FakeByokModels();
    assertThat(catalog("", unmarked).admitted(ORG)).isEmpty();
    assertThat(catalog("", unmarked).find(ORG, null)).isEmpty();
    assertThatThrownBy(() -> catalog("", unmarked).require(ORG, "openai"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void theUrlOfTheKeyIsAlwaysTheOneOfTheAdminDeploymentAndTheHostIsItsOwn() {
    var models = new FakeByokModels().with("api-groq-com", "openai-compatible", GROQ, RetentionClass.UNKNOWN);

    var groq = catalog("", models).require(ORG, "api-groq-com");

    assertThat(groq.configuration()).containsOnlyKeys("baseUrl").containsEntry("baseUrl", GROQ);
    assertThat(groq.allowedHosts()).containsExactly("api.groq.com");
    assertThat(groq.label()).isEqualTo("Groq");
    assertThat(groq.retention()).isEqualTo(RetentionClass.UNKNOWN);
  }

  @Test
  void keyFormatIsOnlyCheckedForKnownProvidersAndNewFormatsAreNotRejected() {
    var models = FakeByokModels.openAiAndGemini()
        .with("anthropic", "anthropic", null, RetentionClass.UNKNOWN)
        .with("api-mistral-ai", "openai-compatible", "https://api.mistral.ai/v1", RetentionClass.UNKNOWN);
    var catalog = catalog("openai,gemini,anthropic,api-mistral-ai", models);

    assertThat(catalog.require(ORG, "openai").keyPrefix()).isEqualTo("sk-");
    assertThat(catalog.require(ORG, "openai").minKeyLength()).isEqualTo(20);
    assertThat(catalog.require(ORG, "anthropic").keyPrefix()).isEqualTo("sk-ant-");
    assertThat(catalog.require(ORG, "gemini").keyPrefix()).isEmpty();
    assertThat(catalog.require(ORG, "api-mistral-ai").keyPrefix()).isEmpty();
    assertThat(catalog.require(ORG, "api-mistral-ai").maxKeyLength()).isEqualTo(512);
    assertThat(catalog.require(ORG, "gemini").allowedHosts()).containsExactly("generativelanguage.googleapis.com");
    assertThat(catalog.require(ORG, "anthropic").allowedHosts()).containsExactly("api.anthropic.com");
  }

  @Test
  void theProviderTakesTheLeastFavorableRetentionAndTheChatProbeOfItsModels() {
    var chatProbe = new ByokModelPort.Policy(RetentionClass.OWNER_VISIBLE_POSSIBLE, false, null, null,
        ByokModelPort.PROBE_CHAT_1_TOKEN);
    var models = new FakeByokModels()
        .with("api-groq-com", "openai-compatible", GROQ, RetentionClass.NOT_VISIBLE_TO_OWNER)
        .with("api-groq-com", "openai-compatible", GROQ, chatProbe);

    var groq = catalog("", models).require(ORG, "api-groq-com");

    assertThat(groq.retention()).isEqualTo(RetentionClass.OWNER_VISIBLE_POSSIBLE);
    assertThat(groq.probeMode()).isEqualTo(ByokModelPort.PROBE_CHAT_1_TOKEN);
    assertThat(groq.probeModel()).isEqualTo("api-groq-com-model");
  }

  @Test
  void aDeploymentOnAnInternalOrInsecureUrlIsNeverOffered() {
    var models = new FakeByokModels()
        .with("localhost", "openai-compatible", "https://localhost:8443/v1", RetentionClass.UNKNOWN)
        .with("x", "openai-compatible", "http://api.example.com/v1", RetentionClass.UNKNOWN)
        .with("y", "openai-compatible", "https://10.0.0.5/v1", RetentionClass.UNKNOWN)
        .with("z", "openai-compatible", "https://169.254.169.254/latest", RetentionClass.UNKNOWN)
        .with("w", "openai-compatible", "https://user:pass@api.example.com/v1", RetentionClass.UNKNOWN);

    assertThat(catalog("", models).admitted(ORG)).isEmpty();
    assertThat(new StudentKeyCatalog("", "byok-v1", models, true, StudentKeySettingsFixtures.allOn()).admitted(ORG))
        .hasSize(4);
  }

  @Test
  void theSecretsCarryTheTrimmedKeyAndTheProviderNeverPrintsIt() {
    var provider = catalog("gemini", FakeByokModels.openAiAndGemini()).require(ORG, "gemini");

    assertThat(provider.secrets("  abc  ")).containsEntry("apiKey", "abc");
  }

  @Test
  void disabledProviderIsNotAdmitted() {
    var settings = StudentKeySettingsFixtures.allOn();
    when(settings.providerOn(ORG, "gemini")).thenReturn(false);

    var catalog = new StudentKeyCatalog("openai,gemini", "byok-v1", FakeByokModels.openAiAndGemini(), false,
        settings);

    assertThat(catalog.admittedIds(ORG)).containsExactly("openai");
  }

  @Test
  void organizationOffAdmitsNothing() {
    var catalog = new StudentKeyCatalog("openai,gemini", "byok-v1", FakeByokModels.openAiAndGemini(), false,
        StudentKeySettingsFixtures.allOff());

    assertThat(catalog.admitted(ORG)).isEmpty();
  }

  @Test
  void aCatalogProviderIsAdmittedEvenIfTheServerListDoesNotNameItButGeminiNeverEntersThatWay() {
    var providers = mock(ByokProviderPort.class);
    when(providers.existsActive(ORG, "api-groq-com")).thenReturn(true);
    var models = new FakeByokModels().with("api-groq-com", "openai-compatible", GROQ, RetentionClass.UNKNOWN)
        .with("gemini", "gemini", null, RetentionClass.UNKNOWN);
    var catalog = catalog("openai", models);
    catalog.configureCatalog(providers);

    assertThat(catalog.admittedIds(ORG)).containsExactly("api-groq-com");
    assertThat(catalog.allowed(ORG, "gemini")).isFalse();
    assertThat(catalog.allowed(ORG, "api-groq-com")).isTrue();
  }

  @Test
  void credentialModelCannotUseTheCatalogException() {
    var models = mock(ByokModelPort.class);
    var credential = new FakeByokModels().with("api-groq-com", "openai-compatible", GROQ, RetentionClass.UNKNOWN)
        .list(ORG).getFirst();
    when(models.list(ORG)).thenReturn(List.of(credential));
    var providers = mock(ByokProviderPort.class);
    when(providers.existsActive(ORG, "api-groq-com")).thenReturn(true);
    var catalog = new StudentKeyCatalog("openai", "byok-v1", models, false, StudentKeySettingsFixtures.allOn());
    catalog.configureCatalog(providers);

    assertThat(catalog.admitted(ORG)).isEmpty();
  }
  @Test
  void theProvidersOfTheCoursesOfTheStudentAreAddedToThoseOfTheOrganization() {
    var course = UUID.randomUUID();
    var models = mock(ByokModelPort.class);
    when(models.list(ORG)).thenReturn(FakeByokModels.openAiAndGemini().list(ORG));
    when(models.listCourse(ORG, course)).thenReturn(new FakeByokModels()
        .with("llm-example-org", "openai-compatible", "https://llm.example.org/v1", RetentionClass.UNKNOWN)
        .list(ORG));
    var providers = mock(ByokProviderPort.class);
    when(providers.existsActive(ORG, "llm-example-org")).thenReturn(true);
    var catalog = new StudentKeyCatalog("", "byok-v1", models, false, StudentKeySettingsFixtures.allOn());
    catalog.configureCatalog(providers);

    assertThat(catalog.admittedIds(ORG)).containsExactly("openai");
    assertThat(catalog.admittedIds(ORG, List.of(course))).containsExactly("openai", "llm-example-org");
    assertThat(catalog.require(ORG, "llm-example-org", List.of(course)).configuration())
        .containsEntry("baseUrl", "https://llm.example.org/v1");
    assertThatThrownBy(() -> catalog.require(ORG, "llm-example-org")).isInstanceOf(ResourceNotFoundException.class);
  }
}
