package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqLlamaGuardAdapter;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H03-03: the Llama Guard category map in the real {@code application.yml} binds under the provider id the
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
    void llamaGuardCategoriesBindUnderTheAdapterProviderId() throws IOException {
        ModerationSeverityProperties properties = bindApplicationYml();

        assertThat(properties.getCategories()).containsKey(GroqLlamaGuardAdapter.PROVIDER);
        assertThat(properties.getCategories().get(GroqLlamaGuardAdapter.PROVIDER)).hasSize(14);
    }

    @Test
    void parsedLlamaGuardVerdictsGetTheConfiguredSeverity() throws IOException {
        SeverityClassifier classifier = bindApplicationYml().classifier();

        assertThat(classifier.severity(GroqLlamaGuardAdapter.parse("unsafe\nS1"))).isEqualTo(ModerationSeverity.ALTA);
        assertThat(classifier.severity(GroqLlamaGuardAdapter.parse("unsafe\nS10"))).isEqualTo(ModerationSeverity.ALTA);
        assertThat(classifier.severity(GroqLlamaGuardAdapter.parse("unsafe\nS12"))).isEqualTo(ModerationSeverity.MEDIA);
        assertThat(classifier.severity(GroqLlamaGuardAdapter.parse("safe"))).isEqualTo(ModerationSeverity.BAJA);
    }
}
