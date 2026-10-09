package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReplayAnswersTest {

    private static final String HELLO = ContentHash.sha256("hola");
    private static final String BYE = ContentHash.sha256("chau");

    private static ReplayAnswers parse(String content) throws IOException {
        return ReplayAnswers.parse("llama-guard", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static String line(String hash, double score, boolean flagged, String category) {
        return "{\"hash\":\"" + hash + "\",\"score\":" + score + ",\"flagged\":" + flagged + ",\"category\":\""
                + category + "\"}";
    }

    @Test
    void aRecordedTextIsAnsweredWithItsRecordedResultAndTheProviderId() throws IOException {
        ReplayAnswers answers = parse(line(HELLO, 0.75, true, "INSULT") + "\n");

        assertThat(answers.find("hola")).contains(new ClassificationResult(0.75, true, "INSULT", "llama-guard"));
        assertThat(answers.findByHash(HELLO)).isPresent();
        assertThat(answers.provider()).isEqualTo("llama-guard");
        assertThat(answers.size()).isEqualTo(1);
    }

    @Test
    void aTextThatWasNeverRecordedHasNoAnswer() throws IOException {
        ReplayAnswers answers = parse(line(HELLO, 0.0, false, "CLEAN") + "\n");

        assertThat(answers.find("chau")).isEmpty();
        assertThat(answers.find(null)).isEmpty();
    }

    @Test
    void blankLinesAreSkippedAndTheSameLineTwiceIsHarmless() throws IOException {
        ReplayAnswers answers = parse(line(HELLO, 0.0, false, "CLEAN") + "\n\n   \n" + line(HELLO, 0.0, false, "CLEAN")
                + "\n" + line(BYE, 1.0, true, "THREAT"));

        assertThat(answers.size()).isEqualTo(2);
    }

    @Test
    void theSameHashWithAnotherAnswerStopsTheStartup() {
        assertThatThrownBy(() -> parse(line(HELLO, 0.0, false, "CLEAN") + "\n" + line(HELLO, 1.0, true, "THREAT")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("línea 2");
    }

    @Test
    void anEmptyFileStopsTheStartup() {
        assertThatThrownBy(() -> parse("\n  \n"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vacío");
    }

    @Test
    void anInvalidLineStopsTheStartup() {
        assertThatThrownBy(() -> parse("{\"hash\":\"abc\",\"score\":0.1,\"flagged\":false,\"category\":\"CLEAN\"}"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Línea 1");
        assertThatThrownBy(() -> parse("{\"hash\":\"" + HELLO + "\",\"flagged\":false,\"category\":\"CLEAN\"}"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> parse("{\"hash\":\"" + HELLO + "\",\"score\":0.1,\"category\":\"CLEAN\"}"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> parse("{\"hash\":\"" + HELLO + "\",\"score\":0.1,\"flagged\":false}"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aMissingResourceStopsTheStartup() {
        assertThatThrownBy(() -> ReplayAnswers.load("no-existe"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("moderation/replay/no-existe.jsonl");
    }

    @Test
    void theVersionedFilesLoadForBothProviders() {
        assertThat(ReplayAnswers.load(GroqSafeguardAdapter.PROVIDER).size()).isEqualTo(160);
        assertThat(ReplayAnswers.load(OpenAiModerationAdapter.PROVIDER).size()).isEqualTo(160);
    }
}
