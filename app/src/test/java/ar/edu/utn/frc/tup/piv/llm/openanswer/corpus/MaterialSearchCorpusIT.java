package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgLexicalIndexAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Paso 6 del plan léxico: mide la búsqueda del material por enunciado (la que usa el corrector sin
 * respuesta modelo ni fragmento de origen) sobre un Postgres real con el índice {@code spanish}.
 * Cada idioma es una cohorte con el material de sus preguntas (un documento por pregunta); por
 * pregunta se busca por el enunciado con la búsqueda actual (todas las palabras) y con la nueva
 * (cualquier palabra), y se cuenta si trae su fragmento, en qué posición, cuántas salen vacías y
 * cuántos fragmentos de otras preguntas trae. Escribe {@code target/open-answer-material-search.md}.
 */
@DisplayName("G03 · paso 6 — búsqueda del material por enunciado")
class MaterialSearchCorpusIT {

  private static final int TOP_K = 3;
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final double[] FLOORS = {0.0, 0.05, 0.1, 0.15, 0.2, 0.3};

  /** Resultado de una búsqueda para una pregunta. */
  record Outcome(int position, boolean empty, int noise, List<Double> ownScores,
      List<Double> noiseScores) {

    boolean found() {
      return position > 0;
    }
  }

  /** Una pregunta con lo que trajo cada búsqueda. */
  record Row(LexicalCorpus.Question question, Outcome current, Outcome anyTerm) { }

  @Test
  void anyTermFindsTheMaterialMoreOftenThanAllTerms() throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .load()
          .migrate();

      Map<String, UUID> cohortByLanguage = new HashMap<>();
      Map<UUID, String> questionByDocument = new HashMap<>();
      Map<String, List<UUID>> documentsByLanguage = new HashMap<>();
      try (Connection connection = DriverManager.getConnection(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
        for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
          String language = language(question);
          UUID cohort = cohortByLanguage.computeIfAbsent(language, key -> registerCohort(connection));
          // Id fijo por pregunta: los empates de score se resuelven por documento y así el
          // orden, y con él la corrección, no cambia entre corridas.
          UUID document = UUID.nameUUIDFromBytes(question.id().getBytes(StandardCharsets.UTF_8));
          questionByDocument.put(document, question.id());
          documentsByLanguage.computeIfAbsent(language, key -> new ArrayList<>()).add(document);
          seedDocument(connection, document, cohort, question.id() + ".pdf");
          for (int i = 0; i < question.references().size(); i++) {
            seedChunk(connection, document, question.id() + ".pdf", i, question.references().get(i));
          }
        }
      }

      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(new JdbcTemplate(
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())),
          SectionAvailabilityFilter.disabled());

      List<Row> rows = new ArrayList<>();
      Map<String, LexicalCorpus.Question> withCurrent = new LinkedHashMap<>();
      Map<String, LexicalCorpus.Question> withAnyTerm = new LinkedHashMap<>();
      for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
        String language = language(question);
        UUID cohort = cohortByLanguage.get(language);
        List<UUID> documents = documentsByLanguage.get(language);
        List<DocumentChunk> current =
            adapter.searchTopK(cohort, documents, question.statement(), TOP_K);
        List<DocumentChunk> anyTerm =
            adapter.searchAnyTermTopK(cohort, documents, question.statement(), TOP_K);
        rows.add(new Row(question, outcome(current, question.id(), questionByDocument),
            outcome(anyTerm, question.id(), questionByDocument)));
        withCurrent.put(question.id(), withMaterial(question, current));
        withAnyTerm.put(question.id(), withMaterial(question, anyTerm));
      }

      // Ningún texto rompe to_tsquery: signos de su sintaxis, solo palabras vacías o nada.
      UUID spanish = cohortByLanguage.get("es");
      List<UUID> spanishDocs = documentsByLanguage.get("es");
      assertThat(adapter.searchAnyTermTopK(spanish, spanishDocs,
          "¿'observabilidad' & \"logs\" | !métricas: (trazas) <-> sistema:* \\ ?", TOP_K))
          .isNotEmpty();
      assertThat(adapter.searchAnyTermTopK(spanish, spanishDocs, "¿Qué es el de la?", TOP_K))
          .isEmpty();
      assertThat(adapter.searchAnyTermTopK(spanish, spanishDocs, "&|!:()'\"", TOP_K)).isEmpty();

      Map<String, List<LexicalCorpusReport.Metrics>> correction = new LinkedHashMap<>();
      correction.put("Material escrito (acervo)", correction(LexicalCorpus.questions()));
      correction.put("Búsqueda actual (todas las palabras)", correction(withCurrent));
      correction.put("Búsqueda nueva (cualquier palabra)", correction(withAnyTerm));

      String report = report(rows) + correctionReport(correction);
      Path target = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent()
          .getParent().resolve("target");
      Files.createDirectories(target);
      Files.writeString(target.resolve("open-answer-material-search.md"), report,
          StandardCharsets.UTF_8);

      long currentFound = rows.stream().filter(row -> row.current().found()).count();
      long anyTermFound = rows.stream().filter(row -> row.anyTerm().found()).count();
      assertThat(anyTermFound)
          .as("la búsqueda con cualquier término encuentra al menos lo mismo que la actual\n%s", report)
          .isGreaterThanOrEqualTo(currentFound);
      // En español (el idioma del índice) siempre trae el material de la pregunta.
      assertThat(rows)
          .filteredOn(row -> "es".equals(language(row.question())))
          .allMatch(row -> row.anyTerm().found(), "en español siempre trae su fragmento");
      // Lo que no se negocia: con el material que trae la búsqueda nueva, ninguna incorrecta sale
      // correcta, en ningún set ni escenario.
      assertThat(correction.get("Búsqueda nueva (cualquier palabra)"))
          .as("incorrectas sugeridas como correctas con el material buscado\n%s", report)
          .allSatisfy(metrics -> assertThat(metrics.overall().falseCorrect()).isEmpty());
    }
  }

  // Como RagStatementMaterialSearch: el texto de cada fragmento, sin vacíos ni repetidos y en el
  // orden de la búsqueda (el piso léxico es 0 y todo lo que trae tiene score positivo).
  private static LexicalCorpus.Question withMaterial(
      LexicalCorpus.Question question, List<DocumentChunk> chunks) {
    List<String> material = chunks.stream().map(DocumentChunk::contentText)
        .filter(text -> text != null && !text.isBlank()).distinct().toList();
    return new LexicalCorpus.Question(question.id(), question.set(), question.topic(),
        question.language(), question.statement(), material, question.referenceAnswer());
  }

  private static List<LexicalCorpusReport.Metrics> correction(
      Map<String, LexicalCorpus.Question> questions) {
    List<LexicalCorpusReport.Metrics> metrics = new ArrayList<>();
    for (LexicalCorpusReport.Scenario scenario : LexicalCorpusReport.Scenario.values()) {
      metrics.add(LexicalCorpusReport.measure(questions, LexicalCorpus.practice(), "practice", scenario));
      metrics.add(LexicalCorpusReport.measure(questions, LexicalCorpus.exam(), "exam", scenario));
    }
    return metrics;
  }

  private static String correctionReport(Map<String, List<LexicalCorpusReport.Metrics>> correction) {
    StringBuilder md = new StringBuilder(1024)
        .append("\n## Corrección con el material de cada búsqueda\n\n")
        .append("Acuerdo / incorrectas como correctas / correctas como incorrectas / sin material.\n\n")
        .append("| Material | Set | Con respuesta modelo | Solo material |\n|---|---|---|---|\n");
    correction.forEach((label, metrics) -> {
      for (String set : List.of("practice", "exam")) {
        md.append("| ").append(label).append(" | ").append(set);
        for (LexicalCorpusReport.Scenario scenario : LexicalCorpusReport.Scenario.values()) {
          LexicalCorpusReport.Tally t = metrics.stream()
              .filter(m -> m.set().equals(set) && m.scenario() == scenario)
              .findFirst().orElseThrow().overall();
          md.append(" | ").append(t.agreed()).append(" / ").append(t.falseCorrect().size())
              .append(" / ").append(t.falseIncorrect().size()).append(" / ").append(t.noSupport().size());
        }
        md.append(" |\n");
      }
    });
    return md.toString();
  }

  private static Outcome outcome(
      List<DocumentChunk> chunks, String questionId, Map<UUID, String> questionByDocument) {
    int position = 0;
    int noise = 0;
    List<Double> own = new ArrayList<>();
    List<Double> other = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      DocumentChunk chunk = chunks.get(i);
      if (questionId.equals(questionByDocument.get(chunk.documentId()))) {
        own.add(chunk.similarityScore());
        if (position == 0) {
          position = i + 1;
        }
      } else {
        noise++;
        other.add(chunk.similarityScore());
      }
    }
    return new Outcome(position, chunks.isEmpty(), noise, own, other);
  }

  private static String report(List<Row> rows) {
    StringBuilder md = new StringBuilder(2048)
        .append("# Búsqueda del material por enunciado (paso 6)\n\n")
        .append("Índice `spanish`, top-k ").append(TOP_K)
        .append(", una cohorte por idioma con el material de sus preguntas.\n\n")
        .append("## Por idioma y set\n\n")
        .append("| Idioma | Set | Preguntas | Encuentra (actual / nueva) | Pos. 1 (actual / nueva)")
        .append(" | Vacías (actual / nueva) | Ruido (actual / nueva) |\n")
        .append("|---|---|---|---|---|---|---|\n");
    Map<String, List<Row>> groups = new LinkedHashMap<>();
    for (Row row : rows) {
      groups.computeIfAbsent(language(row.question()) + "|" + row.question().set(),
          key -> new ArrayList<>()).add(row);
      groups.computeIfAbsent(language(row.question()) + "|todos", key -> new ArrayList<>()).add(row);
    }
    groups.put("total|todos", rows);
    groups.forEach((key, group) -> {
      String[] parts = key.split("\\|");
      md.append("| ").append(parts[0]).append(" | ").append(parts[1]).append(" | ")
          .append(group.size()).append(" | ")
          .append(count(group, true, 'f')).append(" / ").append(count(group, false, 'f'))
          .append(" | ")
          .append(count(group, true, '1')).append(" / ").append(count(group, false, '1'))
          .append(" | ")
          .append(count(group, true, 'e')).append(" / ").append(count(group, false, 'e'))
          .append(" | ")
          .append(noise(group, true)).append(" / ").append(noise(group, false)).append(" |\n");
    });

    md.append("\n## Piso del score normalizado (búsqueda nueva)\n\n")
        .append("| Idioma | Piso | Encuentra | Ruido | Vacías |\n|---|---|---|---|---|\n");
    for (String language : List.of("es", "en", "pt")) {
      List<Row> group = rows.stream().filter(row -> language.equals(language(row.question())))
          .toList();
      for (double floor : FLOORS) {
        int found = 0;
        int noise = 0;
        int empty = 0;
        for (Row row : group) {
          long own = row.anyTerm().ownScores().stream().filter(score -> score >= floor).count();
          long other = row.anyTerm().noiseScores().stream().filter(score -> score >= floor).count();
          found += own > 0 ? 1 : 0;
          noise += (int) other;
          empty += own + other == 0 ? 1 : 0;
        }
        md.append("| ").append(language).append(" | ").append(format(floor)).append(" | ")
            .append(found).append(" | ").append(noise).append(" | ").append(empty).append(" |\n");
      }
    }

    md.append("\n## Detalle (búsqueda nueva)\n\n")
        .append("| Pregunta | Actual | Nueva: posición | Nueva: scores propios | Nueva: scores ruido |\n")
        .append("|---|---|---|---|---|\n");
    for (Row row : rows) {
      md.append("| ").append(row.question().id()).append(" | ")
          .append(row.current().empty() ? "vacía" : "pos. " + row.current().position())
          .append(" | ").append(row.anyTerm().found() ? row.anyTerm().position() : "—")
          .append(" | ").append(scores(row.anyTerm().ownScores()))
          .append(" | ").append(scores(row.anyTerm().noiseScores())).append(" |\n");
    }
    return md.toString();
  }

  private static long count(List<Row> group, boolean current, char what) {
    return group.stream().map(row -> current ? row.current() : row.anyTerm()).filter(outcome ->
        switch (what) {
          case 'f' -> outcome.found();
          case '1' -> outcome.position() == 1;
          default -> outcome.empty();
        }).count();
  }

  private static int noise(List<Row> group, boolean current) {
    return group.stream().mapToInt(row -> (current ? row.current() : row.anyTerm()).noise()).sum();
  }

  private static String scores(List<Double> values) {
    return values.isEmpty() ? "—"
        : String.join(", ", values.stream().map(MaterialSearchCorpusIT::format).toList());
  }

  private static String format(double value) {
    return String.format(Locale.ROOT, "%.3f", value);
  }

  private static String language(LexicalCorpus.Question question) {
    return String.valueOf(question.language()).toLowerCase(Locale.ROOT);
  }

  /**
   * Registra la cohorte en su organización: desde V223 cada documento nuevo necesita una, y
   * V196 la completa a partir de {@code course_organizations}.
   */
  private static UUID registerCohort(Connection connection) {
    UUID cohort = UUID.randomUUID();
    try (PreparedStatement statement = connection.prepareStatement(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)")) {
      statement.setObject(1, cohort);
      statement.setObject(2, ORGANIZATION);
      statement.executeUpdate();
    } catch (java.sql.SQLException failure) {
      throw new IllegalStateException("No se pudo registrar la cohorte del corpus", failure);
    }
    return cohort;
  }

  private static void seedDocument(Connection connection, UUID id, UUID cohort, String fileName)
      throws Exception {
    try (PreparedStatement statement = connection.prepareStatement(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
            + " page_count, chunk_count, active) values (?, ?, ?, 1, 1, 2, true)")) {
      statement.setObject(1, id);
      statement.setObject(2, cohort);
      statement.setString(3, fileName);
      statement.executeUpdate();
    }
  }

  private static void seedChunk(
      Connection connection, UUID documentId, String documentName, int chunkIndex, String content)
      throws Exception {
    try (PreparedStatement statement = connection.prepareStatement(
        "insert into llm.rag_chunks (document_id, document_name, page_number, chunk_index,"
            + " content, section_title) values (?, ?, 1, ?, ?, null)")) {
      statement.setObject(1, documentId);
      statement.setString(2, documentName);
      statement.setInt(3, chunkIndex);
      statement.setString(4, content);
      statement.executeUpdate();
    }
  }
}
