package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRetrieval;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.pgvector.PGvector;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Recuperación combinada del cuaderno con Postgres real: un alumno solo
 * recupera sus propias fuentes, nunca las de otro ni las de otra cohorte, y
 * el corpus del curso no ve el material propio. */
@DisplayName("Recuperación combinada del cuaderno del alumno")
class NotebookRetrievalIT extends AbstractIntegrationIT {
  private static final String CHUNK_TEXT =
      "Una pila es una estructura de datos LIFO: el último en entrar es el primero en salir.";
  private static final SupportPolicy POLICY = new SupportPolicy(0.5, 5, 1);

  @Autowired NotebookRetrieval retrieval;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired RagQueryService courseQuery;

  private final UUID course = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID otherStudent = UUID.randomUUID();

  private UUID sourceId;
  private EmbeddingResult vector;

  @BeforeEach
  void indexAnOwnSource() {
    ownCourse(course);
    vector = embeddings.embed(CHUNK_TEXT, Duration.ofSeconds(5));
    sourceId = jdbc.queryForObject("insert into llm.notebook_sources (organization_id,"
        + " course_cohort_id, learner_id, kind, name, content_hash, state, chunk_count, embedding_model)"
        + " values (?, ?, ?, 'FILE', 'mi-resumen.pdf', ?, 'READY', 1, ?) returning id", UUID.class,
        TestOrganization.ID, course, student, "hash-" + UUID.randomUUID(), vector.model());
    jdbc.update("insert into llm.notebook_source_chunks (source_id, course_cohort_id, learner_id,"
        + " page_number, chunk_index, content, embedding) values (?, ?, ?, 1, 0, ?, ?)",
        sourceId, course, student, CHUNK_TEXT, new PGvector(vector.vector()));
  }

  private static CallerIdentity actor(UUID learner) {
    return CallerIdentity.ofUser(learner, "req-notebook-it", "00-trace-notebook-it");
  }

  @org.junit.jupiter.api.AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.notebook_sources where course_cohort_id = ?", course);
  }

  @Test
  void theStudentRecoversTheirOwnSourceAndNobodyElseDoes() {
    var mine = retrieval.retrieve(course, actor(student), CHUNK_TEXT, Set.of(), Set.of(sourceId), POLICY);
    var someoneElse = retrieval.retrieve(course, actor(otherStudent), CHUNK_TEXT, Set.of(), Set.of(sourceId),
        POLICY);
    var anotherCourse = retrieval.retrieve(otherCourse, actor(student), CHUNK_TEXT, Set.of(), Set.of(sourceId),
        POLICY);

    assertThat(mine.evidence()).extracting(DocumentChunk::documentId).containsExactly(sourceId);
    assertThat(someoneElse.evidence()).isEmpty();
    assertThat(anotherCourse.evidence()).isEmpty();
  }

  @Test
  void anOwnSourceThatIsNotAmongTheChosenOnesIsNotRecovered() {
    var result = retrieval.retrieve(course, actor(student), CHUNK_TEXT, Set.of(), Set.of(UUID.randomUUID()),
        POLICY);

    assertThat(result.evidence()).isEmpty();
  }

  @Test
  void theCourseCorpusNeverReturnsTheStudentsOwnMaterial() {
    assertThat(courseQuery.retrieveCohortContext(course, CHUNK_TEXT, 5, false)).isEmpty();
  }

  @Test
  void anOwnSourceWhoseEmbeddingModelChangedDoesNotTakePartUntilItIsReindexed() {
    jdbc.update("update llm.notebook_sources set embedding_model = 'otro:modelo' where id = ?", sourceId);

    var result = retrieval.retrieve(course, actor(student), CHUNK_TEXT, Set.of(), Set.of(sourceId), POLICY);

    assertThat(result.evidence()).isEmpty();
  }
}
