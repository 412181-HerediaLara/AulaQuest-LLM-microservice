package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuthoringHashesTest {
  private final AuthoringHashes hashes = new AuthoringHashes(new ObjectMapper());

  @Test
  void manifestHashSortsByUtf8BytesAndKeepsJacksonCompactEscaping() {
    String content = "línea\n\"x\"\\\u0001😀";
    SnapshotFile supplementary = new SnapshotFile("😀.txt", "ok",
        hashes.sha256("ok"));
    SnapshotFile privateUse = new SnapshotFile("\uE000.txt", content,
        hashes.sha256(content));

    String hash = hashes.manifestSha256(List.of(supplementary, privateUse));

    assertThat(hash)
        .isEqualTo("bba204f54adfb31666c55567131185beba1281c9eced042b49d4293e89ffc4f1");
  }
}
