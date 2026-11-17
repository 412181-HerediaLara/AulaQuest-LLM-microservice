package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookReindexPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.pgvector.PGvector;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Reindexado de fuentes propias con Postgres real: solo se reclama la fuente lista cuyo vector es
 * de otro modelo que el activo en su cohorte, y reemplazar los vectores la deja vigente. */
@DisplayName("Reindexado de las fuentes propias del cuaderno")
class NotebookReindexIT extends AbstractIntegrationIT {
  private static final String ACTIVE = "fake:fake-embedding";

  @Autowired NotebookReindexPort reindex;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void ownTheCourse() {
    ownCourse(course);
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.notebook_sources where course_cohort_id = ?", course);
  }

  private UUID source(String state, String model, String... contents) {
    UUID id = jdbc.queryForObject("insert into llm.notebook_sources (organization_id, course_cohort_id,"
        + " learner_id, kind, name, content_hash, state, chunk_count, embedding_model)"
        + " values (?, ?, ?, 'FILE', 'apunte.pdf', ?, ?, ?, ?) returning id", UUID.class,
        TestOrganization.ID, course, student, "hash-" + UUID.randomUUID(), state, contents.length, model);
    for (int i = 0; i < contents.length; i++) {
      jdbc.update("insert into llm.notebook_source_chunks (source_id, course_cohort_id, learner_id,"
          + " page_number, chunk_index, content, embedding) values (?, ?, ?, 1, ?, ?, ?)",
          id, course, student, i, contents[i], new PGvector(new float[768]));
    }
    return id;
  }

  private String modelOf(UUID id) {
    return jdbc.queryForObject("select embedding_model from llm.notebook_sources where id = ?", String.class, id);
  }

  /** La base es compartida: se reclama hasta dar con la fuente de este caso. */
  private NotebookReindexPort.Stale claimMine(UUID id) {
    for (int i = 0; i < 50; i++) {
      var claimed = reindex.claimStale(Duration.ofMinutes(5));
      if (claimed.isEmpty()) {
        return null;
      }
      if (claimed.get().sourceId().equals(id)) {
        return claimed.get();
      }
    }
    return null;
  }

  @Test
  void claimsAReadySourceOfAnotherModelWithItsTextInOrder() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "primero", "segundo");

    var claimed = claimMine(stale);

    assertThat(claimed).isNotNull();
    assertThat(claimed.contents()).containsExactly("primero", "segundo");
    assertThat(claimed.courseCohortId()).isEqualTo(course);
    assertThat(claimed.organizationId()).isEqualTo(TestOrganization.ID);
  }

  @Test
  void neverClaimsASourceAlreadyOnTheActiveModelNorOneStillBeingRead() {
    UUID current = source("READY", ACTIVE, "vigente");
    UUID reading = source("RUNNING", "onnx-local:otro-modelo", "leyendo");

    assertThat(claimMine(current)).isNull();
    assertThat(claimMine(reading)).isNull();
  }

  @Test
  void aClaimedSourceIsNotClaimedTwiceUntilItsLeaseExpires() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "texto");

    assertThat(claimMine(stale)).isNotNull();
    assertThat(claimMine(stale)).isNull();
    jdbc.update("update llm.notebook_sources set claimed_until = now() - interval '1 minute' where id = ?", stale);
    assertThat(claimMine(stale)).isNotNull();
  }

  @Test
  void replacingTheVectorsLeavesTheSourceOnTheActiveModelAndReleasesIt() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "primero", "segundo");
    var claimed = claimMine(stale);
    float[] vector = new float[768];
    vector[1] = 1f;

    boolean replaced = reindex.replaceVectors(stale, claimed.token(), List.of(vector, vector), ACTIVE);

    assertThat(replaced).isTrue();
    assertThat(modelOf(stale)).isEqualTo(ACTIVE);
    assertThat(claimMine(stale)).isNull();
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_source_chunks where source_id = ?"
        + " and (embedding OPERATOR(llm.<=>) ?) < 0.0001", Integer.class, stale, new PGvector(vector))).isEqualTo(2);
  }

  @Test
  void aWrongTokenOrAMismatchedVectorCountChangesNothing() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "primero", "segundo");
    var claimed = claimMine(stale);

    assertThat(reindex.replaceVectors(stale, UUID.randomUUID(), List.of(new float[768], new float[768]), ACTIVE))
        .isFalse();
    assertThatThrownBy(() -> reindex.replaceVectors(stale, claimed.token(), List.of(new float[768]), ACTIVE))
        .isInstanceOf(RuntimeException.class).hasMessageContaining("un fragmento por vector");
    assertThat(modelOf(stale)).isEqualTo("onnx-local:otro-modelo");
  }

  @Test
  void postponingKeepsTheSourceOutOfTheQueueUntilTheWaitEnds() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "texto");
    var claimed = claimMine(stale);

    assertThat(reindex.postponeAfterFailure(stale, UUID.randomUUID(), n -> Duration.ofHours(1))).isEmpty();
    assertThat(reindex.postponeAfterFailure(stale, claimed.token(), n -> Duration.ofHours(1))).hasValue(1);
    jdbc.update("update llm.notebook_sources set claimed_until = claimed_until - interval '10 minutes'"
        + " where id = ?", stale);
    assertThat(claimMine(stale)).isNull();
    jdbc.update("update llm.notebook_sources set claimed_until = now() - interval '1 minute' where id = ?", stale);
    assertThat(claimMine(stale)).isNotNull();
  }

  @Test
  void consecutiveFailuresAreCountedInTheRowAndResetBySuccess() {
    UUID stale = source("READY", "onnx-local:otro-modelo", "texto");

    assertThat(reindex.postponeAfterFailure(stale, claimMine(stale).token(), n -> Duration.ZERO)).hasValue(1);
    assertThat(reindex.postponeAfterFailure(stale, claimMine(stale).token(), n -> Duration.ZERO)).hasValue(2);
    var claimed = claimMine(stale);
    assertThat(reindex.replaceVectors(stale, claimed.token(), List.of(new float[768]), ACTIVE)).isTrue();
    assertThat(jdbc.queryForObject("select reindex_attempts from llm.notebook_sources where id = ?",
        Integer.class, stale)).isZero();
  }
}
