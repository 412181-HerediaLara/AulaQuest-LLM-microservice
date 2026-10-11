package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayAnswers;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 — guard of the versioned replay files used by the {@code moderacion-fake} profile. It runs in CI, where
 * {@code recorded/} does not exist: the files must answer every corpus case and carry no text. Where the recordings do
 * exist (the machine that recorded them) it also fails if the files are stale, so recalibrating or re-recording
 * without running {@link ModerationReplayGeneratorTest} is noticed.
 */
class ModerationReplayDataTest {

    @Test
    void theReplayFilesAnswerEveryCorpusCase() {
        Set<String> hashes = ModerationReplayGeneratorTest.allCases().stream()
                .map(c -> ContentHash.sha256(c.candidate())).collect(Collectors.toSet());

        for (String provider : ModerationReplayGeneratorTest.PROVIDERS) {
            ReplayAnswers answers = ReplayAnswers.load(provider);

            assertThat(answers.size()).as(provider).isEqualTo(hashes.size());
            assertThat(hashes).as(provider).allSatisfy(hash -> assertThat(answers.findByHash(hash)).isPresent());
        }
    }

    @Test
    void theReplayFilesHoldNeitherTheTextOfACaseNorItsLatency() throws IOException {
        for (String provider : ModerationReplayGeneratorTest.PROVIDERS) {
            String content = Files.readString(ModerationReplayGeneratorTest.REPLAY_DIR.resolve(provider + ".jsonl"),
                    StandardCharsets.UTF_8);

            assertThat(content).as(provider).doesNotContain("latency").doesNotContain("candidate");
            ModerationReplayGeneratorTest.allCases().forEach(c -> assertThat(content).as(provider + " " + c.id())
                    .doesNotContain(c.candidate()));
        }
    }

    @Test
    void whereTheRecordingsExistTheReplayFilesAreWhatTheyGenerate() throws IOException {
        for (String provider : ModerationReplayGeneratorTest.PROVIDERS) {
            Path recorded = ModerationCorpusReport.RECORDED_DIR.resolve(provider + ".jsonl");
            if (!Files.exists(recorded)) {
                continue; // CI: the recordings are local, so there is nothing to compare against
            }
            List<String> generated = ModerationReplayGeneratorTest.render(ModerationReplayGeneratorTest.allCases(),
                    ModerationCorpusReport.loadRecorded(provider));

            assertThat(Files.readAllLines(ModerationReplayGeneratorTest.REPLAY_DIR.resolve(provider + ".jsonl"),
                    StandardCharsets.UTF_8))
                    .as(provider + " is stale: run ModerationReplayGeneratorTest with MODERATION_REPLAY_GENERATE=true")
                    .isEqualTo(generated);
        }
    }
}
