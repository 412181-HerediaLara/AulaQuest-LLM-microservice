package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRetrieval;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.pgvector.PGvector;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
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
  @Autowired RagDocumentRepository documents;
  @Autowired VectorStorePort vectorStore;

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

  private NotebookRetrieval.Result retrieve(UUID cohort, UUID learner, UUID allowedSource) {
    return retrieval.retrieve(new NotebookRetrieval.Query(cohort, actor(learner), CHUNK_TEXT,
        Set.of(), Set.of(allowedSource)), POLICY);
  }

  @org.junit.jupiter.api.AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.notebook_sources where course_cohort_id = ?", course);
    jdbc.update("delete from llm.rag_chunks where document_id in"
        + " (select id from llm.rag_documents where course_cohort_id = ?)", course);
    jdbc.update("delete from llm.rag_documents where course_cohort_id = ?", course);
  }

  @Test
  void theStudentRecoversTheirOwnSourceAndNobodyElseDoes() {
    var mine = retrieve(course, student, sourceId);
    var someoneElse = retrieve(course, otherStudent, sourceId);
    var anotherCourse = retrieve(otherCourse, student, sourceId);

    assertThat(mine.evidence()).extracting(DocumentChunk::documentId).containsExactly(sourceId);
    assertThat(someoneElse.evidence()).isEmpty();
    assertThat(anotherCourse.evidence()).isEmpty();
  }

  @Test
  void anOwnSourceThatIsNotAmongTheChosenOnesIsNotRecovered() {
    var result = retrieve(course, student, UUID.randomUUID());

    assertThat(result.evidence()).isEmpty();
  }

  @Test
  void theCourseCorpusNeverReturnsTheStudentsOwnMaterial() {
    assertThat(courseQuery.retrieveCohortContext(course, CHUNK_TEXT, 5, false)).isEmpty();
  }

  @Test
  void anOwnSourceWhoseEmbeddingModelChangedDoesNotTakePartUntilItIsReindexed() {
    jdbc.update("update llm.notebook_sources set embedding_model = 'otro:modelo' where id = ?", sourceId);

    var result = retrieve(course, student, sourceId);

    assertThat(result.evidence()).isEmpty();
  }

  // SDD 23 §9.1: el incidente de «Observabilidad y Arquitectura de Despliegue».
  // Los vectores se arman con la similitud exacta que se quiere frente a la
  // pregunta, para no depender del modelo de embeddings de los tests.
  private static final String TWO_TOPICS = "haceme un resumen sobre observabilidad y despliegue";

  private float[] withSimilarity(float[] query, double similarity, int seed) {
    int n = query.length;
    double norm = 0;
    for (float x : query) {
      norm += x * x;
    }
    norm = Math.sqrt(norm);
    double[] q = new double[n];
    for (int i = 0; i < n; i++) {
      q[i] = query[i] / norm;
    }
    double[] u = new double[n];
    u[Math.floorMod(seed, n)] = 1;
    u[Math.floorMod(seed * 7 + 3, n)] += 0.5;
    double dot = 0;
    for (int i = 0; i < n; i++) {
      dot += u[i] * q[i];
    }
    double un = 0;
    for (int i = 0; i < n; i++) {
      u[i] -= dot * q[i];
      un += u[i] * u[i];
    }
    un = Math.sqrt(un);
    double rest = Math.sqrt(1 - similarity * similarity);
    float[] v = new float[n];
    for (int i = 0; i < n; i++) {
      v[i] = (float) (similarity * q[i] + rest * u[i] / un);
    }
    return v;
  }

  private record Indexed(double similarity, String pageType, String text) { }

  private UUID indexCourseDocument(String name, EmbeddingResult question, List<Indexed> fragments) {
    UUID id = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(id, course, OffsetDateTime.now()),
        new RagDocument.Metadata(name, 100, fragments.size(), fragments.size(), "preview"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    List<DocumentChunk> chunks = new ArrayList<>();
    List<EmbeddingResult> vectors = new ArrayList<>();
    for (int i = 0; i < fragments.size(); i++) {
      Indexed fragment = fragments.get(i);
      chunks.add(DocumentChunk.nuevo(course, id, name, i + 1, 0, fragment.text())
          .conClasificacion(fragment.pageType(), null));
      // Mismo proveedor y modelo que la pregunta: es el modelo activo del curso.
      vectors.add(new EmbeddingResult(withSimilarity(question.vector(), fragment.similarity(), id.hashCode() + i * 31),
          question.provider(), question.model()));
    }
    vectorStore.indexChunks(id, chunks, vectors);
    return id;
  }

  private static String prose(String topic, int i) {
    return "La " + topic + " es un tema central de la materia, explicado en el apartado " + i
        + ". Se estudia con ejemplos concretos de sistemas distribuidos en produccion.";
  }

  private UUID[] indexTheIncident(EmbeddingResult question) {
    List<Indexed> observability = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      observability.add(new Indexed(0.95 - i * 0.001, null, prose("observabilidad", i)));
    }
    List<Indexed> deployment = new ArrayList<>();
    deployment.add(new Indexed(0.80, "TABLE", "| Estrategia | Riesgo |\n| --- | --- |\n| Canary " + 1 + " | Bajo |"));
    deployment.add(new Indexed(0.79, "DIAGRAM", "Tipo: DIAGRAMA_DOCUMENTO Interpretacion: ciclo de despliegue."));
    deployment.add(new Indexed(0.75, null, prose("arquitectura de despliegue", 1)));
    deployment.add(new Indexed(0.74, null, prose("arquitectura de despliegue", 2)));
    return new UUID[] {
      indexCourseDocument("observability.pdf", question, observability),
      indexCourseDocument("despliegue.pdf", question, deployment)};
  }

  @Test
  void aChosenSourceThatTheGlobalTopLeavesOutReachesTheModelWithItsProse() {
    EmbeddingResult question = embeddings.embed(TWO_TOPICS, Duration.ofSeconds(5));
    UUID[] docs = indexTheIncident(question);
    UUID observability = docs[0];
    UUID deployment = docs[1];

    var result = retrieval.retrieve(new NotebookRetrieval.Query(course, actor(student), TWO_TOPICS,
        Set.of(observability, deployment), Set.of()), POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId).contains(observability, deployment);
    assertThat(result.evidence()).filteredOn(c -> c.documentId().equals(deployment))
        .hasSize(2)
        .allSatisfy(c -> assertThat(c.pageType()).isNull());
  }

  @Test
  void withASingleChosenSourceTheEvidenceIsTheLegacyTopK() {
    EmbeddingResult question = embeddings.embed(TWO_TOPICS, Duration.ofSeconds(5));
    UUID observability = indexTheIncident(question)[0];

    var result = retrieval.retrieve(new NotebookRetrieval.Query(course, actor(student), TWO_TOPICS,
        Set.of(observability), Set.of()), POLICY);

    assertThat(result.evidence()).hasSize(POLICY.topK())
        .extracting(DocumentChunk::documentId).containsOnly(observability);
    assertThat(result.evidence()).extracting(DocumentChunk::pageNumber).containsExactlyInAnyOrder(1, 2, 3, 4, 5);
  }

  // AC3 con una sola fuente mixta (revisión de la PR #567): la prosa que quedó
  // fuera del top-K viejo, pero sobre el umbral, no entra por el cupo ni
  // desplaza a una tabla mejor rankeada.
  @Test
  void withASingleMixedChosenSourceTheProseBelowTheTopKDoesNotEnter() {
    EmbeddingResult question = embeddings.embed(TWO_TOPICS, Duration.ofSeconds(5));
    List<Indexed> mixed = new ArrayList<>();
    for (int i = 0; i < POLICY.topK(); i++) {
      mixed.add(new Indexed(0.95 - i * 0.01, "TABLE",
          "| Estrategia " + i + " | Riesgo |\n| --- | --- |\n| Canary | Bajo |"));
    }
    // Sin palabras de la pregunta: así el bono léxico del re-ranking no la sube
    // por encima de las tablas y sigue siendo el caso «prosa debajo del top-K».
    mixed.add(new Indexed(0.80, null, "Contenido general del apunte sobre el tema " + 1 + "."));
    mixed.add(new Indexed(0.79, null, "Contenido general del apunte sobre el tema " + 2 + "."));
    UUID mixedSource = indexCourseDocument("mixta.pdf", question, mixed);

    var result = retrieval.retrieve(new NotebookRetrieval.Query(course, actor(student), TWO_TOPICS,
        Set.of(mixedSource), Set.of()), POLICY);

    assertThat(result.evidence()).hasSize(POLICY.topK())
        .extracting(DocumentChunk::documentId).containsOnly(mixedSource);
    assertThat(result.evidence()).extracting(DocumentChunk::pageNumber)
        .containsExactlyInAnyOrder(1, 2, 3, 4, 5);
    assertThat(result.evidence()).extracting(DocumentChunk::pageType).containsOnly("TABLE");
  }
}
