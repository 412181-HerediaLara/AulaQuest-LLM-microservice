package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H03-03: the safeguard category map in the real {@code application.yml} binds under the provider id the
 * adapter reports, so a verdict parsed from Groq ends with the configured severity.
 */
class ModerationSeverityCategoriesBindingTest {

  private static ModerationSeverityProperties bindApplicationYml() throws IOException {
    StandardEnvironment env = new StandardEnvironment();
    new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
        .forEach(env.getPropertySources()::addLast);
    return new Binder(ConfigurationPropertySources.get(env))
        .bind("llm.moderation.severity", ModerationSeverityProperties.class)
        .orElseGet(ModerationSeverityProperties::new);
  }

  @Test
  void safeguardCategoriesBindUnderTheAdapterProviderId() throws IOException {
    ModerationSeverityProperties properties = bindApplicationYml();

    assertThat(properties.getCategories()).containsKey(GroqSafeguardAdapter.PROVIDER);
    assertThat(properties.getCategories().get(GroqSafeguardAdapter.PROVIDER)).hasSize(9);
  }

  @Test
  void parsedSafeguardVerdictsGetTheConfiguredSeverity() throws IOException {
    SeverityClassifier classifier = bindApplicationYml().classifier();

    assertThat(classifier.assess(GroqSafeguardAdapter.parse("{\"violation\":1,\"category\":\"threat\"}")).severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(classifier.assess(GroqSafeguardAdapter.parse("{\"violation\":1,\"category\":\"hate\"}")).severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(classifier.assess(GroqSafeguardAdapter.parse("{\"violation\":1,\"category\":\"insult\"}")).severity()).isEqualTo(ModerationSeverity.MEDIA);
    assertThat(classifier.assess(GroqSafeguardAdapter.parse("{\"violation\":0,\"category\":\"none\"}")).severity()).isEqualTo(ModerationSeverity.BAJA);
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "self_harm", "self-harm", "self harm", " Self_Harm ", "SELFHARM", "suicide",
      "hate", "hate speech", "Hate-Speech", "privacy"})
  void categoryVariantsOfAHighSeverityCategoryStayHigh(String category) throws IOException {
    SeverityClassifier classifier = bindApplicationYml().classifier();

    assertThat(classifier.assess(GroqSafeguardAdapter.parse(verdict(category))).severity())
        .as(category).isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void aCategoryOutsideThePolicyIsStillMedia() throws IOException {
    SeverityClassifier classifier = bindApplicationYml().classifier();

    assertThat(classifier.assess(GroqSafeguardAdapter.parse(verdict("something else"))).severity())
        .isEqualTo(ModerationSeverity.MEDIA);
  }

  private static String verdict(String category) {
    return "{\"violation\":1,\"category\":\"" + category + "\"}";
  }
}
