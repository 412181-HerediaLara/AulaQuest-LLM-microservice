package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * H06-01: the queue repository writes statuses as SQL literals, so the enum and the SQL must not drift apart.
 */
class RemoderationStatusTest {

    private static final Path QUEUE_REPOSITORY = Path.of("src", "main", "java", "ar", "edu", "utn", "frc", "tup",
            "piv", "llm", "moderation", "infrastructure", "persistence", "ModerationRemoderationQueueJdbcRepository.java");

    @Test
    void enumListsTheThreeQueueStates() {
        assertThat(RemoderationStatus.values()).containsExactly(
                RemoderationStatus.PENDING, RemoderationStatus.DONE, RemoderationStatus.FAILED);
        assertThat(RemoderationStatus.valueOf("FAILED")).isEqualTo(RemoderationStatus.FAILED);
    }

    @Test
    void everyStateIsTheOneTheQueueRepositoryWrites() throws IOException {
        String sql = Files.readString(QUEUE_REPOSITORY);

        assertThat(Arrays.stream(RemoderationStatus.values()).map(Enum::name))
                .allSatisfy(state -> assertThat(sql).contains("'" + state + "'"));
    }
}
