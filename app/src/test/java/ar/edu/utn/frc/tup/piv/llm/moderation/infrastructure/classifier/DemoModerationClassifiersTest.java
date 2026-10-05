package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** EP-08 / H07-02: the demo profile runs moderation with canned providers and no API keys. */
class DemoModerationClassifiersTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
            .withUserConfiguration(OpenAiModerationAdapter.class, GroqLlamaGuardAdapter.class,
                    DemoModerationClassifiers.class);

    private final SeverityClassifier severity = new SeverityClassifier(
            Map.of("default", new SeverityThresholds(0.50, 0.85)),
            Map.of(GroqLlamaGuardAdapter.PROVIDER, Map.of("S1", ModerationSeverity.ALTA, "S5", ModerationSeverity.MEDIA)));

    private final DemoModerationClassifiers.DemoProviderState state = new DemoModerationClassifiers.DemoProviderState();

    private final List<ModerationClassifierPort> demoProviders = List.of(
            new DemoModerationClassifiers.DemoOpenAiClassifier(state),
            new DemoModerationClassifiers.DemoLlamaGuardClassifier(state));

    private static ClassificationRequest candidate(String text, String... context) {
        List<ContextMessage> messages = context.length == 0 ? List.of()
                : List.of(new ContextMessage(-1, "a1", context[0]));
        return new ClassificationRequest(text, messages, "curso-42", "student");
    }

    @Test
    void demoProfileReplacesTheRealProviders() {
        runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("demo")).run(context -> {
            assertThat(context).doesNotHaveBean(OpenAiModerationAdapter.class);
            assertThat(context).doesNotHaveBean(GroqLlamaGuardAdapter.class);
            assertThat(context.getBeansOfType(ModerationClassifierPort.class).values())
                    .hasSize(2)
                    .hasOnlyElementsOfTypes(DemoModerationClassifiers.DemoOpenAiClassifier.class,
                            DemoModerationClassifiers.DemoLlamaGuardClassifier.class);
        });
    }

    @Test
    void withoutDemoProfileTheRealProvidersAreUsed() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(OpenAiModerationAdapter.class);
            // Llama Guard is off until H04-07 (Groq decommissioned its model): it needs enabled=true and a model.
            assertThat(context).doesNotHaveBean(GroqLlamaGuardAdapter.class);
            assertThat(context).doesNotHaveBean(DemoModerationClassifiers.class);
        });
        runner.withPropertyValues(
                        "llm.moderation.classifiers.llama-guard.enabled=true",
                        "llm.moderation.classifiers.llama-guard.model=some-guard-model")
                .run(context -> assertThat(context).hasSingleBean(GroqLlamaGuardAdapter.class));
    }

    @Test
    void startupWarnsThatTheDemoProfileIsActiveOnlyWhenItIs() {
        Logger logger = (Logger) LoggerFactory.getLogger(DemoModerationClassifiers.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            runner.run(context -> assertThat(logs.list).isEmpty());
            runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("demo"))
                    .run(context -> assertThat(logs.list)
                            .singleElement()
                            .satisfies(event -> {
                                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                                assertThat(event.getFormattedMessage()).contains("Perfil demo activo");
                            }));
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void definitionExamplesGetTheExpectedSeverityFromBothProviders() {
        for (ModerationClassifierPort provider : demoProviders) {
            assertThat(severity.severity(provider.classify(candidate("che boludo, ¡aprobé!", "¿cómo te fue?"))))
                    .as("friendly boludo").isEqualTo(ModerationSeverity.BAJA);
            assertThat(severity.severity(provider.classify(candidate("sos un pelotudo", "dejá de molestar"))))
                    .as("insult").isEqualTo(ModerationSeverity.MEDIA);
            assertThat(severity.severity(provider.classify(candidate("sé dónde vivís, cuidate a la salida"))))
                    .as("veiled threat").isEqualTo(ModerationSeverity.ALTA);
        }
    }

    // H07-03 — §2.3 case 6: only omni is down, so omni fails but Llama Guard still answers.
    @Test
    void outageOfOneProviderFailsOnlyThatProviderAndCountsEveryCall() {
        state.setOutage(OpenAiModerationAdapter.PROVIDER, true);

        assertThatThrownBy(() -> demoProviders.get(0).classify(candidate("hola")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Simulated outage");
        assertThat(demoProviders.get(1).classify(candidate("hola")).flagged()).isFalse();

        assertThat(state.isDown(OpenAiModerationAdapter.PROVIDER)).isTrue();
        assertThat(state.isDown(GroqLlamaGuardAdapter.PROVIDER)).isFalse();
        assertThat(state.calls(OpenAiModerationAdapter.PROVIDER)).isEqualTo(1);
        assertThat(state.calls(GroqLlamaGuardAdapter.PROVIDER)).isEqualTo(1);
    }

    // H07-03 — §2.3 case 7: no provider given means all of them, and turning it off brings them back.
    @Test
    void outageWithoutProviderAffectsAllOfThemUntilTurnedOff() {
        state.setOutage(null, true);
        for (ModerationClassifierPort provider : demoProviders) {
            assertThatThrownBy(() -> provider.classify(candidate("hola"))).isInstanceOf(IllegalStateException.class);
        }

        state.setOutage(null, false);
        for (ModerationClassifierPort provider : demoProviders) {
            assertThat(provider.classify(candidate("hola")).flagged()).isFalse();
        }
        assertThat(state.providers()).containsExactly(OpenAiModerationAdapter.PROVIDER, GroqLlamaGuardAdapter.PROVIDER);
    }

    @Test
    void outageOfAnUnknownProviderIsRejected() {
        assertThatThrownBy(() -> state.setOutage("gemini", true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("gemini");
    }

    /** The breaker keys and the verdicts carry the real provider ids, so the Round Robin panel is the real one. */
    @Test
    void demoProvidersKeepTheRealProviderIds() {
        assertThat(demoProviders.get(0).providerId()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
        assertThat(demoProviders.get(1).providerId()).isEqualTo(GroqLlamaGuardAdapter.PROVIDER);
        assertThat(demoProviders.get(0).classify(candidate("hola")).provider()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
        assertThat(demoProviders.get(1).classify(candidate("hola")).provider()).isEqualTo(GroqLlamaGuardAdapter.PROVIDER);
    }

    /** The canned phrases match whole words: "forro" is an insult, "reforro" or "forrosa" are not. */
    @Test
    void cannedPhrasesMatchWholeWordsOnly() {
        for (ModerationClassifierPort provider : demoProviders) {
            assertThat(provider.classify(candidate("callate, forro!")).flagged()).as("forro").isTrue();
            assertThat(provider.classify(candidate("el reforro del abrigo")).flagged()).as("reforro").isFalse();
            assertThat(provider.classify(candidate("la forrosa idea")).flagged()).as("forrosa").isFalse();
        }
    }
}
