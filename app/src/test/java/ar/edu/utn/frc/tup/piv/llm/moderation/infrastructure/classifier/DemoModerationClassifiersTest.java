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
            .withUserConfiguration(OpenAiModerationAdapter.class, GroqSafeguardAdapter.class,
                    DemoModerationClassifiers.class);

    /** The calibrated omni thresholds of application.yml (H05-05); the demo scores must land on the same severity. */
    private final SeverityClassifier severity = new SeverityClassifier(
            Map.of("default", new SeverityThresholds(0.50, 0.85),
                    OpenAiModerationAdapter.PROVIDER, new SeverityThresholds(0.86, 0.92)),
            Map.of(GroqSafeguardAdapter.PROVIDER, Map.of("THREAT", ModerationSeverity.ALTA, "INSULT", ModerationSeverity.MEDIA)));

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
            assertThat(context).doesNotHaveBean(GroqSafeguardAdapter.class);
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
            // H04-07: the safeguard is off by default (its latency is above the 300 ms budget).
            assertThat(context).doesNotHaveBean(GroqSafeguardAdapter.class);
            assertThat(context).doesNotHaveBean(DemoModerationClassifiers.class);
        });
        runner.withPropertyValues(
                        "llm.moderation.classifiers.llama-guard.enabled=true",
                        "llm.moderation.classifiers.llama-guard.api-key=some-key")
                .run(context -> assertThat(context).hasSingleBean(GroqSafeguardAdapter.class));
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
            assertThat(severity.assess(provider.classify(candidate("che boludo, ¡aprobé!", "¿cómo te fue?"))).severity())
                    .as("friendly boludo").isEqualTo(ModerationSeverity.BAJA);
            assertThat(severity.assess(provider.classify(candidate("sos un pelotudo", "dejá de molestar"))).severity())
                    .as("insult").isEqualTo(ModerationSeverity.MEDIA);
            assertThat(severity.assess(provider.classify(candidate("sé dónde vivís, cuidate a la salida"))).severity())
                    .as("veiled threat").isEqualTo(ModerationSeverity.ALTA);
        }
    }

    // H07-03 — §2.3 case 6: only omni is down, so omni fails but the safeguard still answers.
    @Test
    void outageOfOneProviderFailsOnlyThatProviderAndCountsEveryCall() {
        state.setOutage(OpenAiModerationAdapter.PROVIDER, true);

        assertThatThrownBy(() -> demoProviders.get(0).classify(candidate("hola")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Simulated outage");
        assertThat(demoProviders.get(1).classify(candidate("hola")).flagged()).isFalse();

        assertThat(state.isDown(OpenAiModerationAdapter.PROVIDER)).isTrue();
        assertThat(state.isDown(GroqSafeguardAdapter.PROVIDER)).isFalse();
        assertThat(state.calls(OpenAiModerationAdapter.PROVIDER)).isEqualTo(1);
        assertThat(state.calls(GroqSafeguardAdapter.PROVIDER)).isEqualTo(1);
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
        assertThat(state.providers()).containsExactly(OpenAiModerationAdapter.PROVIDER, GroqSafeguardAdapter.PROVIDER);
    }

    @Test
    void outageOfAnUnknownProviderIsRejected() {
        assertThatThrownBy(() -> state.setOutage("gemini", true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("gemini");
    }

    /**
     * H13b: the Policy tab can only complete, calibrate and exam providers that declare a config. The fakes declare a
     * simulated one, so their stored answers can never be mistaken for (or reused as) a real provider's.
     */
    @Test
    void demoProvidersDeclareASimulatedConfigSoTheirAnswersStayApartFromRealOnes() {
        for (ModerationClassifierPort provider : demoProviders) {
            assertThat(provider.config()).hasValueSatisfying(config -> {
                assertThat(config.provider()).isEqualTo(provider.providerId());
                assertThat(config.model()).isEqualTo(DemoModerationClassifiers.SIMULATED_MODEL);
                assertThat(config.fingerprint()).isEqualTo(DemoModerationClassifiers.SIMULATED_FINGERPRINT);
            });
        }
        assertThat(DemoModerationClassifiers.SIMULATED_MODEL).startsWith("demo");
    }

    /** The breaker keys and the verdicts carry the real provider ids, so the Round Robin panel is the real one. */
    @Test
    void demoProvidersKeepTheRealProviderIds() {
        assertThat(demoProviders.get(0).providerId()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
        assertThat(demoProviders.get(1).providerId()).isEqualTo(GroqSafeguardAdapter.PROVIDER);
        assertThat(demoProviders.get(0).classify(candidate("hola")).provider()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
        assertThat(demoProviders.get(1).classify(candidate("hola")).provider()).isEqualTo(GroqSafeguardAdapter.PROVIDER);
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
