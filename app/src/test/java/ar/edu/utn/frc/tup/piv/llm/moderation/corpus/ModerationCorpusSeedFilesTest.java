package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

/** MOD-H09 (H09-T04): la copia que siembra la base ({@code moderation/seed/}) es idéntica
 * a la que usa el gate de CI ({@code moderation/}). Si alguien edita una y no la otra, falla. */
class ModerationCorpusSeedFilesTest {

  @ParameterizedTest
  @ValueSource(strings = {"calibration-set.jsonl", "golden-set.jsonl"})
  void theSeedCopyIsIdenticalToTheCiFile(String file) throws IOException {
    assertThat(lines("moderation/seed/" + file))
        .as("moderation/seed/%s vs moderation/%s", file, file)
        .isEqualTo(lines("moderation/" + file));
  }

  private static List<String> lines(String path) throws IOException {
    try (InputStream in = new ClassPathResource(path).getInputStream()) {
      return Arrays.stream(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"))
          .filter(l -> !l.isBlank())
          .toList();
    }
  }
}
