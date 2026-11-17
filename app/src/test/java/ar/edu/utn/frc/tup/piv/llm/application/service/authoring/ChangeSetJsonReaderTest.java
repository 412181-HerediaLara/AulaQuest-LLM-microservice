package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChangeSetJsonReaderTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final AuthoringHashes hashes = new AuthoringHashes(mapper);
  private final ChangeSetJsonReader reader = new ChangeSetJsonReader(mapper);
  private final UUID request = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final String base = "abc123";
  private AuthoringRequest stored;
  private String before;
  private String snapshotHash;

  @BeforeEach
  void setUp() {
    SnapshotFile readme = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    SnapshotFile main = new SnapshotFile("src/Main.java", "class Main {}\n",
        hashes.sha256("class Main {}\n"));
    List<SnapshotFile> snapshot = List.of(readme, main);
    before = readme.sha256();
    snapshotHash = hashes.manifestSha256(snapshot);
    stored = new AuthoringRequest(
        request, cohort, challenge, UUID.randomUUID(), "key", "payload", base, snapshotHash,
        "Agregá validaciones", snapshot, AuthoringStatus.PENDING, 0, Instant.now(), null, null,
        null, "req-1", "trace", null, Instant.now(), Instant.now(), null);
  }

  @Test
  void acceptsAValidChangeSetWithAllOperationKinds() {
    String json = payload(
        """
        [
          {"operation":"MODIFY","path":"README.md","before_sha256":"%s","after_content":"# Hola 2\\n"},
          {"operation":"CREATE","path":"src/New.java","before_sha256":null,"after_content":"class New {}\\n"},
          {"operation":"DELETE","path":"src/Main.java","before_sha256":"%s","after_content":null}
        ]
        """.formatted(before, hashes.sha256("class Main {}\n")));

    AuthoringChangeSet changeSet = reader.read(json, stored);

    assertThat(changeSet.requestId()).isEqualTo(request);
    assertThat(changeSet.operations()).hasSize(3);
    assertThat(changeSet.operations().get(0).operation()).isEqualTo(AuthoringOperationKind.MODIFY);
  }

  @Test
  void createRequiresNonEmptyButAllowsWhitespaceOnlyContent() {
    String whitespace = payload(
        """
        [{"operation":"CREATE","path":"src/Blank.txt","before_sha256":null,
          "after_content":"   "}]
        """);
    assertThat(reader.read(whitespace, stored).operations()).hasSize(1);

    String empty = payload(
        """
        [{"operation":"CREATE","path":"src/Empty.txt","before_sha256":null,
          "after_content":""}]
        """);
    assertThatThrownBy(() -> reader.read(empty, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void modifyAllowsAnEmptyFileButRequiresTheField() {
    String empty = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s","after_content":""}]
        """.formatted(before));
    assertThat(reader.read(empty, stored).operations().get(0).afterContent()).isEmpty();

    String missing = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s","after_content":null}]
        """.formatted(before));
    assertThatThrownBy(() -> reader.read(missing, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void markdownFencesAreAllowedInsideAfterContentButNotOutsideTheJson() {
    String fencedContent = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s",
          "after_content":"```java\\nclass Main {}\\n```"}]
        """.formatted(before));
    assertThat(reader.read(fencedContent, stored).operations().get(0).afterContent())
        .contains("```java");

    assertThat(reader.read("```json\n" + payload(validOps()) + "\n```", stored).operations())
        .hasSize(1);
  }

  @Test
  void rejectsNumericCoercionNumericEnumsAndDuplicateFields() {
    assertThatThrownBy(() -> reader.read(
            payload("[]").replace("\"schema_version\":1", "\"schema_version\":1.5"), stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
    assertThatThrownBy(() -> reader.read(
            payload("[]").replace("\"schema_version\":1", "\"schema_version\":\"1\""), stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);

    String numericOperation = payload(
        """
        [{"operation":0,"path":"README.md","before_sha256":"%s","after_content":"x"}]
        """.formatted(before));
    assertThatThrownBy(() -> reader.read(numericOperation, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);

    String duplicate = payload("[]")
        .replace("\"schema_version\":1", "\"schema_version\":1,\"schema_version\":1");
    assertThatThrownBy(() -> reader.read(duplicate, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void rejectsUnknownFields() {
    String json = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s",
          "after_content":"# Hola 2\\n","extra":1}]
        """.formatted(before));

    assertThatThrownBy(() -> reader.read(json, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void toleratesFencesAndProseAroundTheObjectButStaysStrictInside() {
    String json = payload(validOps());
    assertThat(reader.read("Here you go:\n```json\n" + json + "\n```\nDone.", stored)
        .operations()).hasSize(1);
    assertThat(reader.read(json + " texto", stored).operations()).hasSize(1);
    String unknown = json.replace("\"summary\"", "\"extra\":1,\"summary\"");
    assertThatThrownBy(() -> reader.read("```json\n" + unknown + "\n```", stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void bracesInsideStringsDoNotBreakTheExtraction() {
    String json = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s",
          "after_content":"if (x) { \\"}\\" }"}]
        """.formatted(before));
    assertThat(reader.read("```\n" + json + "\n``` {tail", stored)
        .operations().get(0).afterContent()).contains("}");
  }

  @Test
  void aTruncatedObjectIsRejected() {
    String json = payload(validOps());
    assertThatThrownBy(() -> reader.read("```json\n" + json.substring(0, json.length() - 5), stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  private String validOps() {
    return """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s","after_content":"# Hola 2\\n"}]
        """.formatted(before);
  }

  @Test
  void rejectsAnEmptyOrNullResponse() {
    for (String raw : List.of("", "   ", "null")) {
      assertThatThrownBy(() -> reader.read(raw, stored))
          .as("raw response [%s]", raw)
          .isInstanceOf(InvalidAuthoringChangeSetException.class);
    }
  }

  @Test
  void rejectsAnUnsupportedSchemaVersionAndAMissingSummary() {
    String wrongVersion = payload("[]").replace("\"schema_version\":1", "\"schema_version\":2");
    assertThatThrownBy(() -> reader.read(wrongVersion, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);

    String noSummary =
        payload("[]").replace("\"summary\":\"Agrega validaciones\",", "\"summary\":\"\",");
    assertThatThrownBy(() -> reader.read(noSummary, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void rejectsGitTraversalAndAbsolutePaths() {
    for (String path : List.of(".git/config", "../x", "/etc/passwd", "src/../x")) {
      String json = payload(
          """
          [{"operation":"CREATE","path":"%s","before_sha256":null,"after_content":"x"}]
          """.formatted(path));
      assertThatThrownBy(() -> reader.read(json, stored))
          .as(path)
          .isInstanceOf(InvalidAuthoringChangeSetException.class);
    }
  }

  @Test
  void rejectsWrongBeforeHashAndCrossedContext() {
    String wrongBefore = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s",
          "after_content":"x"}]
        """.formatted("0".repeat(64)));
    assertThatThrownBy(() -> reader.read(wrongBefore, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);

    String crossed = payload("[]")
        .replace(request.toString(), UUID.randomUUID().toString());
    assertThatThrownBy(() -> reader.read(crossed, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  @Test
  void rejectsDuplicatePathsAndEmptyOperations() {
    String duplicate = payload(
        """
        [{"operation":"MODIFY","path":"README.md","before_sha256":"%s","after_content":"a"},
         {"operation":"DELETE","path":"README.md","before_sha256":"%s","after_content":null}]
        """.formatted(before, before));
    assertThatThrownBy(() -> reader.read(duplicate, stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);

    assertThatThrownBy(() -> reader.read(payload("[]"), stored))
        .isInstanceOf(InvalidAuthoringChangeSetException.class);
  }

  private String payload(String operations) {
    return """
        {"schema_version":1,"request_id":"%s","course_cohort_id":"%s","challenge_id":"%s",
         "base_revision":"%s","snapshot_sha256":"%s","summary":"Agrega validaciones",
         "operations":%s}
        """.formatted(request, cohort, challenge, base, snapshotHash, operations);
  }
}
