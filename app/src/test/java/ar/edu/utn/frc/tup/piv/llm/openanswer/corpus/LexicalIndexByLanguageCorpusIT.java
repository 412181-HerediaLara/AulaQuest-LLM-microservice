package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgLexicalIndexAdapter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalLanguage;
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
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Registro 2026-11-17 (paso 7 del plan léxico): mide el índice léxico por idioma sobre Postgres real
 * con la migración V286. Indexa el acervo léxico (una cohorte por idioma) primero todo en español,
 * como antes, y después cada documento en el idioma de su pregunta, y compara las dos búsquedas:
 * la del tutor (todas las palabras) y la del corrector (cualquier palabra). También mide un apunte en
 * español con términos en inglés, que con el idioma declarado ({@code es}) no cambia. Escribe
 * {@code target/rag-lexical-index-by-language.md}.
 */
@DisplayName("G03 · paso 7 — índice léxico por idioma")
class LexicalIndexByLanguageCorpusIT {

  private static final int TOP_K = 3;
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  /** Apunte en español con términos técnicos en inglés: se declara {@code es} y queda en español. */
  private static final List<String> SPANISH_NOTE = List.of(
      "Un UpDownCounter es un instrumento de OpenTelemetry que registra valores que suben y bajan,"
          + " como la cantidad de requests en curso o el tamaño de una cola.",
      "Los logs estructurados se escriben en formato JSON con campos fijos: timestamp, level,"
          + " message y trace_id, para poder filtrarlos y correlacionarlos con las trazas.",
      "Las Four Golden Signals son latencia, tráfico, errores y saturación: miden la salud de un"
          + " servicio desde el punto de vista del usuario.");

  /** Consultas del apunte en español, con la posición esperada de su fragmento. */
  private static final Map<String, Integer> SPANISH_NOTE_QUERIES = new LinkedHashMap<>();

  static {
    SPANISH_NOTE_QUERIES.put("¿Qué hace un UpDownCounter?", 0);
    SPANISH_NOTE_QUERIES.put("¿Cómo se escriben los logs estructurados?", 1);
    SPANISH_NOTE_QUERIES.put("¿Cuáles son las Four Golden Signals?", 2);
  }

  /** Resultado de las dos búsquedas para una pregunta. */
  record Found(int tutor, int corrector) { }

  @Test
  void theMaterialInEnglishOrPortugueseIsFoundInItsOwnLanguage() throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .placeholders(Map.of("existing_data_organization_id", ORGANIZATION.toString()))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .load()
          .migrate();

      Map<String, UUID> cohortByLanguage = new HashMap<>();
      Map<UUID, String> questionByDocument = new HashMap<>();
      Map<String, List<UUID>> documentsByLanguage = new HashMap<>();
      UUID noteCohort;
      UUID note = UUID.nameUUIDFromBytes("apunte-es-con-ingles".getBytes(StandardCharsets.UTF_8));
      try (Connection connection = DriverManager.getConnection(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
        for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
          String language = language(question);
          UUID cohort = cohortByLanguage.computeIfAbsent(language,
              key -> registerCohort(connection, "acervo-" + key));
          // Ids fijos: los empates de score se resuelven por documento.
          UUID document = UUID.nameUUIDFromBytes(question.id().getBytes(StandardCharsets.UTF_8));
          questionByDocument.put(document, question.id());
          documentsByLanguage.computeIfAbsent(language, key -> new ArrayList<>()).add(document);
          seedDocument(connection, document, cohort, question.id() + ".pdf");
          for (int i = 0; i < question.references().size(); i++) {
            seedChunk(connection, document, question.id() + ".pdf", i, question.references().get(i));
          }
        }
        noteCohort = registerCohort(connection, "apunte");
        seedDocument(connection, note, noteCohort, "apunte.pdf");
        for (int i = 0; i < SPANISH_NOTE.size(); i++) {
          seedChunk(connection, note, "apunte.pdf", i, SPANISH_NOTE.get(i));
        }
      }

      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc);
      // Revisión del PR #515: la consulta por idioma se arma con la configuración de cada idioma
      // como constante; se guarda la última para pedirle el plan a Postgres.
      List<Object> lastQuery = new ArrayList<>();
      PgLexicalIndexAdapter byLanguage = new PgLexicalIndexAdapter(new JdbcTemplate(
          jdbc.getDataSource()) {
        @Override
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
          lastQuery.clear();
          lastQuery.add(sql);
          lastQuery.addAll(List.of(args));
          return super.query(sql, mapper, args);
        }
      }, true);

      Map<String, Found> before = search(adapter, cohortByLanguage, documentsByLanguage,
          questionByDocument);
      Map<String, List<DocumentChunk>> noteBefore = searchNote(adapter, noteCohort, note);
      Map<String, LexicalCorpus.Question> materialBefore =
          material(adapter, cohortByLanguage, documentsByLanguage);
      // Encendido y con todo en español, se encuentra lo mismo que apagado.
      Map<String, Found> beforeByLanguage = search(byLanguage, cohortByLanguage,
          documentsByLanguage, questionByDocument);

      // Cada documento en el idioma de su pregunta, como lo dejaría la ingesta con el interruptor
      // encendido. El apunte se declara en español: setLanguage(ES) no cambia nada.
      documentsByLanguage.forEach((language, documents) -> documents.forEach(
          document -> adapter.setLanguage(document, LexicalLanguage.fromIso(language))));
      adapter.setLanguage(note, LexicalLanguage.ES);

      Map<String, Found> after = search(byLanguage, cohortByLanguage, documentsByLanguage,
          questionByDocument);
      Map<String, List<DocumentChunk>> noteAfter = searchNote(byLanguage, noteCohort, note);
      Map<String, LexicalCorpus.Question> materialAfter =
          material(byLanguage, cohortByLanguage, documentsByLanguage);
      String plan = plan(postgres, lastQuery);
      Map<String, Long> generatedMismatches = generatedMismatches(jdbc);

      Map<String, List<LexicalCorpusReport.Metrics>> correction = new LinkedHashMap<>();
      correction.put("todo en español", correction(materialBefore));
      correction.put("por idioma", correction(materialAfter));

      String report = report(before, after) + correctionReport(correction)
          + noteReport(noteBefore, noteAfter);
      Path target = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent()
          .getParent().resolve("target");
      Files.createDirectories(target);
      Files.writeString(target.resolve("rag-lexical-index-by-language.md"), report,
          StandardCharsets.UTF_8);

      assertThat(beforeByLanguage).as("encendido con todo en español\n%s", report)
          .isEqualTo(before);
      // Revisión del PR #515: la búsqueda por idioma usa el índice GIN.
      assertThat(plan).as("plan de la búsqueda por idioma").contains("rag_chunks_tsv_idx");
      // Revisión del PR #515: el CASE de la migración y LexicalLanguage dicen lo mismo.
      assertThat(generatedMismatches).as("content_tsv distinto de la configuración del idioma")
          .containsOnlyKeys("es", "en", "pt").allSatisfy((language, mismatches) ->
              assertThat(mismatches).as(language).isZero());
      // El material en español no cambia: ni el tutor ni el corrector traen otra cosa.
      for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
        if ("es".equals(language(question))) {
          assertThat(after.get(question.id())).as("%s\n%s", question.id(), report)
              .isEqualTo(before.get(question.id()));
        }
      }
      assertThat(ids(noteAfter)).as("apunte en español con términos en inglés\n%s", report)
          .isEqualTo(ids(noteBefore));
      SPANISH_NOTE_QUERIES.forEach((query, index) ->
          assertThat(noteAfter.get(query)).as("%s\n%s", query, report).isNotEmpty()
              .first().extracting(DocumentChunk::chunkIndex).isEqualTo(index));
      // Lo que no se negocia: con el material por idioma ninguna incorrecta sale correcta.
      assertThat(correction.get("por idioma"))
          .as("incorrectas sugeridas como correctas con el material por idioma\n%s", report)
          .allSatisfy(metrics -> assertThat(metrics.overall().falseCorrect()).isEmpty());
      // En inglés y portugués, en su idioma se encuentra al menos lo mismo que en español.
      for (String language : List.of("en", "pt")) {
        assertThat(count(after, language, true)).as("tutor en %s\n%s", language, report)
            .isGreaterThanOrEqualTo(count(before, language, true));
        assertThat(count(after, language, false)).as("corrector en %s\n%s", language, report)
            .isGreaterThanOrEqualTo(count(before, language, false));
      }
    }
  }

  // Plan de la condición léxica de la última consulta, sola y sin barrido secuencial: con pocas
  // filas Postgres prefiere el índice por documento, y lo que se comprueba es que cada rama del OR
  // se puede resolver con el GIN (la configuración llega como constante, no leída de la fila).
  private static String plan(PostgreSQLContainer<?> postgres, List<Object> lastQuery)
      throws java.sql.SQLException {
    String sql = (String) lastQuery.get(0);
    String match = sql.substring(sql.indexOf(") and ((c.lexical_language") + ") and ".length(),
        sql.indexOf(" order by "));
    StringBuilder plan = new StringBuilder();
    try (Connection connection = DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
      connection.createStatement().execute("set enable_seqscan = off");
      try (PreparedStatement explain = connection.prepareStatement(
          "explain select c.id from llm.rag_chunks c where " + match)) {
        // Los valores de la condición son los tres anteriores al topK.
        int languages = LexicalLanguage.values().length;
        for (int i = 0; i < languages; i++) {
          explain.setObject(i + 1, lastQuery.get(lastQuery.size() - 1 - languages + i));
        }
        try (var rows = explain.executeQuery()) {
          while (rows.next()) {
            plan.append(rows.getString(1)).append('\n');
          }
        }
      }
    }
    return plan.toString();
  }

  // Por idioma, fragmentos cuyo content_tsv (el CASE de la migración) no coincide con el que
  // arma la configuración de LexicalLanguage.
  private static Map<String, Long> generatedMismatches(JdbcTemplate jdbc) {
    Map<String, Long> mismatches = new LinkedHashMap<>();
    for (LexicalLanguage language : LexicalLanguage.values()) {
      String config = "'" + language.textSearchConfig() + "'::regconfig";
      Long rows = jdbc.queryForObject("select count(*) from llm.rag_chunks where"
          + " lexical_language = ?", Long.class, language.code());
      assertThat(rows).as("fragmentos en %s", language.code()).isPositive();
      mismatches.put(language.code(), jdbc.queryForObject("select count(*) from llm.rag_chunks"
          + " where lexical_language = ? and content_tsv is distinct from"
          + " (setweight(to_tsvector(" + config + ", coalesce(section_title, '')), 'A')"
          + " || setweight(to_tsvector(" + config + ", content), 'B'))",
          Long.class, language.code()));
    }
    return mismatches;
  }

  private static Map<String, Found> search(PgLexicalIndexAdapter adapter,
      Map<String, UUID> cohortByLanguage, Map<String, List<UUID>> documentsByLanguage,
      Map<UUID, String> questionByDocument) {
    Map<String, Found> found = new LinkedHashMap<>();
    for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
      String language = language(question);
      UUID cohort = cohortByLanguage.get(language);
      List<UUID> documents = documentsByLanguage.get(language);
      found.put(question.id(), new Found(
          position(adapter.searchTopK(cohort, documents, question.statement(), TOP_K),
              question.id(), questionByDocument),
          position(adapter.searchAnyTermTopK(cohort, documents, question.statement(), TOP_K),
              question.id(), questionByDocument)));
    }
    return found;
  }

  // El material de la búsqueda del corrector, como en RagStatementMaterialSearch.
  private static Map<String, LexicalCorpus.Question> material(PgLexicalIndexAdapter adapter,
      Map<String, UUID> cohortByLanguage, Map<String, List<UUID>> documentsByLanguage) {
    Map<String, LexicalCorpus.Question> withMaterial = new LinkedHashMap<>();
    for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
      String language = language(question);
      List<String> material = adapter.searchAnyTermTopK(cohortByLanguage.get(language),
              documentsByLanguage.get(language), question.statement(), TOP_K).stream()
          .map(DocumentChunk::contentText).filter(text -> text != null && !text.isBlank())
          .distinct().toList();
      withMaterial.put(question.id(), new LexicalCorpus.Question(question.id(), question.set(),
          question.topic(), question.language(), question.statement(), material,
          question.referenceAnswer()));
    }
    return withMaterial;
  }

  private static Map<String, List<DocumentChunk>> searchNote(
      PgLexicalIndexAdapter adapter, UUID cohort, UUID note) {
    Map<String, List<DocumentChunk>> found = new LinkedHashMap<>();
    SPANISH_NOTE_QUERIES.keySet().forEach(query ->
        found.put(query, adapter.searchAnyTermTopK(cohort, List.of(note), query, TOP_K)));
    return found;
  }

  private static Map<String, List<Integer>> ids(Map<String, List<DocumentChunk>> found) {
    Map<String, List<Integer>> ids = new LinkedHashMap<>();
    found.forEach((query, chunks) ->
        ids.put(query, chunks.stream().map(DocumentChunk::chunkIndex).toList()));
    return ids;
  }

  private static int position(
      List<DocumentChunk> chunks, String questionId, Map<UUID, String> questionByDocument) {
    for (int i = 0; i < chunks.size(); i++) {
      if (questionId.equals(questionByDocument.get(chunks.get(i).documentId()))) {
        return i + 1;
      }
    }
    return 0;
  }

  private static long count(Map<String, Found> found, String language, boolean tutor) {
    return LexicalCorpus.questions().values().stream()
        .filter(question -> language.equals(language(question)))
        .map(question -> found.get(question.id()))
        .filter(result -> (tutor ? result.tutor() : result.corrector()) > 0)
        .count();
  }

  private static List<LexicalCorpusReport.Metrics> correction(
      Map<String, LexicalCorpus.Question> questions) {
    return List.of(
        LexicalCorpusReport.measure(questions, LexicalCorpus.practice(), "practice",
            LexicalCorpusReport.Scenario.MATERIAL_ONLY),
        LexicalCorpusReport.measure(questions, LexicalCorpus.exam(), "exam",
            LexicalCorpusReport.Scenario.MATERIAL_ONLY));
  }

  private static String report(Map<String, Found> before, Map<String, Found> after) {
    StringBuilder md = new StringBuilder(2048)
        .append("# Índice léxico por idioma (paso 7)\n\n")
        .append("Acervo léxico, una cohorte por idioma, top-k ").append(TOP_K).append(".\n\n")
        .append("## Preguntas cuyo fragmento aparece en el top-k\n\n")
        .append("| Idioma | Preguntas | Tutor, todo en español | Tutor, por idioma |")
        .append(" Corrector, todo en español | Corrector, por idioma |\n")
        .append("|---|---|---|---|---|---|\n");
    for (String language : List.of("es", "en", "pt")) {
      long total = LexicalCorpus.questions().values().stream()
          .filter(question -> language.equals(language(question))).count();
      md.append("| ").append(language).append(" | ").append(total)
          .append(" | ").append(count(before, language, true))
          .append(" | ").append(count(after, language, true))
          .append(" | ").append(count(before, language, false))
          .append(" | ").append(count(after, language, false)).append(" |\n");
    }
    md.append("\n## Preguntas que cambian\n\n")
        .append("| Pregunta | Tutor antes | Tutor después | Corrector antes | Corrector después |\n")
        .append("|---|---|---|---|---|\n");
    before.forEach((id, was) -> {
      Found now = after.get(id);
      if (!was.equals(now)) {
        md.append("| ").append(id).append(" | ").append(was.tutor()).append(" | ")
            .append(now.tutor()).append(" | ").append(was.corrector()).append(" | ")
            .append(now.corrector()).append(" |\n");
      }
    });
    return md.toString();
  }

  private static String correctionReport(Map<String, List<LexicalCorpusReport.Metrics>> correction) {
    StringBuilder md = new StringBuilder(512)
        .append("\n## Corrección solo con el material del corrector\n\n")
        .append("Acuerdo / incorrectas como correctas / correctas como incorrectas / sin material.\n\n")
        .append("| Índice | practice | exam |\n|---|---|---|\n");
    correction.forEach((label, metrics) -> {
      md.append("| ").append(label);
      metrics.forEach(m -> {
        LexicalCorpusReport.Tally t = m.overall();
        md.append(" | ").append(t.agreed()).append('/').append(t.total()).append(" / ")
            .append(t.falseCorrect().size()).append(" / ").append(t.falseIncorrect().size())
            .append(" / ").append(t.noSupport().size());
      });
      md.append(" |\n");
    });
    md.append("\nPor idioma (practice + exam), acuerdo / correctas como incorrectas:\n\n")
        .append("| Índice | es | en | pt |\n|---|---|---|---|\n");
    correction.forEach((label, metrics) -> {
      md.append("| ").append(label);
      for (LexicalCorpus.Language language : List.of(LexicalCorpus.Language.ES,
          LexicalCorpus.Language.EN, LexicalCorpus.Language.PT)) {
        int agreed = 0;
        int total = 0;
        int falseIncorrect = 0;
        for (LexicalCorpusReport.Metrics m : metrics) {
          LexicalCorpusReport.Tally t = m.byLanguage().get(language);
          if (t != null) {
            agreed += t.agreed();
            total += t.total();
            falseIncorrect += t.falseIncorrect().size();
          }
        }
        md.append(" | ").append(agreed).append('/').append(total).append(" / ")
            .append(falseIncorrect);
      }
      md.append(" |\n");
    });
    return md.toString();
  }

  private static String noteReport(Map<String, List<DocumentChunk>> before,
      Map<String, List<DocumentChunk>> after) {
    StringBuilder md = new StringBuilder(512)
        .append("\n## Apunte en español con términos en inglés (declarado `es`)\n\n")
        .append("| Consulta | Fragmentos antes | Fragmentos después |\n|---|---|---|\n");
    Map<String, List<Integer>> was = ids(before);
    Map<String, List<Integer>> now = ids(after);
    was.forEach((query, chunks) -> md.append("| ").append(query).append(" | ").append(chunks)
        .append(" | ").append(now.get(query)).append(" |\n"));
    return md.toString();
  }

  private static String language(LexicalCorpus.Question question) {
    return String.valueOf(question.language()).toLowerCase(Locale.ROOT);
  }

  // Cohorte con id fijo, registrada en su organización (V196/V223).
  private static UUID registerCohort(Connection connection, String label) {
    UUID cohort = UUID.nameUUIDFromBytes(("cohorte-" + label).getBytes(StandardCharsets.UTF_8));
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
