package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqLlamaGuardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * H05-05: el {@link ModerationRoundRobinConfig} asigna a cada clasificador el provider que reporta
 * su adapter, para que coincida con las claves de severidad del YAML (omni-moderation, llama-guard),
 * y envuelve cada clasificador con el breaker (H04-04 fix).
 */
class ModerationRoundRobinConfigTest {

    @Test
    void providerOfUsesAdapterReportedProvider() {
        assertThat(ModerationRoundRobinConfig.providerOf(mock(OpenAiModerationAdapter.class)))
                .isEqualTo(OpenAiModerationAdapter.PROVIDER);
        assertThat(ModerationRoundRobinConfig.providerOf(mock(GroqLlamaGuardAdapter.class)))
                .isEqualTo(GroqLlamaGuardAdapter.PROVIDER);
    }

    @Test
    void providerOfFallsBackToSimpleNameForUnknownClassifier() {
        assertThat(ModerationRoundRobinConfig.providerOf(new CustomClassifier()))
                .isEqualTo("customclassifier");
    }

    @Test
    void routerWrapsClassifiersSoBreakerOpensAfterFailures() {
        ModerationRoundRobinConfig config = new ModerationRoundRobinConfig();
        ModerationProviderResilience resilience =
                new ModerationProviderResilience(300, 2, 50, 30000, new SimpleMeterRegistry());

        // Un clasificador que siempre falla: con minimum-calls=2 el breaker debe abrirse.
        var router = config.moderationRouter(List.of(new CustomClassifier()), resilience);

        var request = new ClassificationRequest("x", List.of(), "curso", "student");
        for (int i = 0; i < 2; i++) {
            router.classify(request);
        }

        assertThat(resilience.stateOf("customclassifier")).isEqualTo(CircuitBreaker.State.OPEN);
    }

    /** Clase con nombre propio para que {@code getSimpleName()} no sea vacío. */
    static class CustomClassifier implements ModerationClassifierPort {
        @Override
        public ClassificationResult classify(ClassificationRequest request) {
            throw new RuntimeException("provider down");
        }
    }
}