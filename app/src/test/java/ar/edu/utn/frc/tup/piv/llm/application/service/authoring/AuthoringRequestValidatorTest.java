package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthoringRequestValidatorTest {
  private static final int LIMIT = 200;
  private static final int MAX_SNAPSHOT_FILES = 100;
  private static final int MAX_SNAPSHOT_BYTES = 262_144;
  private static final String BASE_REVISION = "base-1";
  private static final String KEY = "key";
  private static final String CONTENT = "# Hola\n";

  private final AuthoringHashes hashes = new AuthoringHashes(new ObjectMapper());
  private final UUID cohort = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private AuthoringRequestValidator validator;
  private SnapshotFile file;

  @BeforeEach
  void setUp() {
    validator = new AuthoringRequestValidator(hashes);
    file = file("README.md", CONTENT);
  }

  @Test
  void acceptsIdempotencyKeyAndBaseRevisionAtTheLimit() {
    String key = "k".repeat(LIMIT);
    String baseRevision = "a".repeat(LIMIT);

    assertThatCode(() -> validator.validate(cohort, command(baseRevision), key, teacher))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsIdempotencyKeyOverTheLimit() {
    var rejected =
        catchThrowableOfType(
            () ->
                validator.validate(
                    cohort, command(BASE_REVISION), "k".repeat(LIMIT + 1), teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations())
        .contains("Idempotency-Key exceeds the maximum of 200 characters");
  }

  @Test
  void rejectsBaseRevisionOverTheLimit() {
    var rejected =
        catchThrowableOfType(
            () ->
                validator.validate(
                    cohort, command("a".repeat(LIMIT + 1)), KEY, teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations())
        .contains("base_revision exceeds the maximum of 200 characters");
  }

  @Test
  void acceptsSnapshotWithExactlyOneHundredFiles() {
    assertThatCode(
            () ->
                validator.validate(
                    cohort, command(BASE_REVISION, snapshotOf(MAX_SNAPSHOT_FILES)), KEY, teacher))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsSnapshotWithMoreThanOneHundredFiles() {
    var rejected =
        catchThrowableOfType(
            () ->
                validator.validate(
                    cohort,
                    command(BASE_REVISION, snapshotOf(MAX_SNAPSHOT_FILES + 1)),
                    KEY,
                    teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations()).contains("snapshot exceeds the maximum of 100 files");
  }

  @Test
  void acceptsSnapshotContentAtExactlyTheByteLimit() {
    assertThatCode(
            () ->
                validator.validate(
                    cohort,
                    command(
                        BASE_REVISION,
                        List.of(file("big.txt", "a".repeat(MAX_SNAPSHOT_BYTES)))),
                    KEY,
                    teacher))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsSnapshotContentOneByteOverTheLimit() {
    var rejected =
        catchThrowableOfType(
            () ->
                validator.validate(
                    cohort,
                    command(
                        BASE_REVISION,
                        List.of(file("big.txt", "a".repeat(MAX_SNAPSHOT_BYTES + 1)))),
                    KEY,
                    teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations())
        .contains("snapshot exceeds the maximum of 262144 bytes of content");
  }

  @Test
  void countsUtf8BytesInsteadOfCharacters() {
    String exactBytes = "ñ".repeat(MAX_SNAPSHOT_BYTES / 2);
    String overBytes = "ñ".repeat(MAX_SNAPSHOT_BYTES / 2 + 1);

    assertThatCode(
            () ->
                validator.validate(
                    cohort, command(BASE_REVISION, List.of(file("acentos.txt", exactBytes))), KEY,
                    teacher))
        .doesNotThrowAnyException();

    var rejected =
        catchThrowableOfType(
            () ->
                validator.validate(
                    cohort, command(BASE_REVISION, List.of(file("acentos.txt", overBytes))), KEY,
                    teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations())
        .contains("snapshot exceeds the maximum of 262144 bytes of content");
  }

  @Test
  void keepsExistingRequiredChecks() {
    var rejected =
        catchThrowableOfType(
            () -> validator.validate(cohort, command(" "), " ", teacher),
            InvalidAuthoringRequestException.class);

    assertThat(rejected.violations())
        .contains("Idempotency-Key is required", "base_revision is required");
  }

  private AuthoringRequestService.Command command(String baseRevision) {
    return command(baseRevision, List.of(file));
  }

  private AuthoringRequestService.Command command(
      String baseRevision, List<SnapshotFile> snapshot) {
    return new AuthoringRequestService.Command(
        challenge,
        baseRevision,
        hashes.manifestSha256(snapshot),
        "Agregá validaciones",
        snapshot);
  }

  private List<SnapshotFile> snapshotOf(int count) {
    return IntStream.range(0, count)
        .mapToObj(index -> file("file-" + index + ".txt", CONTENT))
        .toList();
  }

  private SnapshotFile file(String path, String content) {
    return new SnapshotFile(path, content, hashes.sha256(content));
  }
}
