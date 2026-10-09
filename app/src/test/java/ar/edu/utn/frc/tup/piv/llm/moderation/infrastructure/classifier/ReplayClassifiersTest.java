package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReplayClassifiersTest {

    private static ReplayAnswers answers(String provider, String text, double score, boolean flagged, String category)
            throws IOException {
        String line = "{\"hash\":\"" + ContentHash.sha256(text) + "\",\"score\":" + score + ",\"flagged\":" + flagged
                + ",\"category\":\"" + category + "\"}";
        return ReplayAnswers.parse(provider, new ByteArrayInputStream(line.getBytes(StandardCharsets.UTF_8)));
    }

    private static ClassificationRequest request(String text) {
        return new ClassificationRequest(text, List.of(), "curso", "student");
    }

    private static ReplayClassifiers replay() throws IOException {
        return new ReplayClassifiers(answers("llama-guard", "hola", 1.0, true, "THREAT"),
                answers("omni-moderation", "hola", 0.5, true, "HARASSMENT"));
    }

    @Test
    void theTwoClassifiersKeepTheRealProviderIdsInPriorityOrder() throws IOException {
        assertThat(replay().all()).extracting(ModerationClassifierPort::providerId)
                .containsExactly("llama-guard", "omni-moderation");
    }

    @Test
    void eachOneAnswersWithItsOwnRecording() throws IOException {
        ReplayClassifiers replay = replay();

        assertThat(replay.all().get(0).classify(request("hola")))
                .isEqualTo(new ClassificationResult(1.0, true, "THREAT", "llama-guard"));
        assertThat(replay.all().get(1).classify(request("hola")))
                .isEqualTo(new ClassificationResult(0.5, true, "HARASSMENT", "omni-moderation"));
    }

    @Test
    void anUnrecordedTextFailsTheProviderWithoutRevealingTheText() throws IOException {
        ReplayClassifiers replay = replay();

        assertThatThrownBy(() -> replay.all().get(0).classify(request("un texto secreto")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("llama-guard")
                .hasMessageContaining(ContentHash.sha256("un texto secreto").substring(0, 8))
                .hasMessageNotContaining("secreto");
    }
}
