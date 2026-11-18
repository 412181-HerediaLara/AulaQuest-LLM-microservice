package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.RagStatementMaterialSearch;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgLexicalIndexAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerMaterialProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.TikaDocumentExtractionAdapter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.OffsetDateTime;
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
 * Registro 2026-11-14: mide la búsqueda del material por enunciado de punta a punta
 * ({@link RagStatementMaterialSearch} sobre Postgres real) con y sin las dos limpiezas: sin las
 * palabras vacías del enunciado y sin las líneas repetidas del documento. Dos materiales:
 * <ul>
 *   <li>el acervo léxico (un documento por pregunta, sin encabezados), para ver que no empeora;</li>
 *   <li>un apunte de cátedra sintético, partido como en producción (Tika no, pero sí
 *   {@link TextChunker} con el tamaño de producción): encabezado en cada página y, en la misma
 *   cohorte, una clase grabada y un resumen de otro tema. Reproduce la planilla de pruebas del
 *   equipo del 2026-11-11.</li>
 * </ul>
 * Con {@code -Dopen-answer.material-pdf=<ruta>} también corre las preguntas del apunte contra
 * ese PDF, extraído con Tika como en producción. Escribe {@code target/open-answer-material-cleanup.md}.
 */
@DisplayName("G03 · material del corrector sin palabras vacías ni encabezados")
class MaterialCleanupCorpusIT {

  private static final int TOP_K = 3;
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final String PDF_PROPERTY = "open-answer.material-pdf";

  /** Lo de producción hasta el registro 2026-11-09: las dos limpiezas apagadas. */
  private static final OpenAnswerMaterialProperties BEFORE =
      new OpenAnswerMaterialProperties(TOP_K, 0.3, 0.0, Duration.ofSeconds(3), true, true, false, false);

  /** Solo sin las palabras vacías del enunciado. */
  private static final OpenAnswerMaterialProperties WITHOUT_STOPWORDS =
      new OpenAnswerMaterialProperties(TOP_K, 0.3, 0.0, Duration.ofSeconds(3), true, true, true, false);

  /** Las dos limpiezas, como queda por defecto. */
  private static final OpenAnswerMaterialProperties AFTER =
      new OpenAnswerMaterialProperties(TOP_K, 0.3, 0.0, Duration.ofSeconds(3), true, true, true, true);

  private static final Map<String, OpenAnswerMaterialProperties> VARIANTS = variants();

  /** Correctas marcadas como incorrectas que admite el acervo con las dos limpiezas. */
  private static final Map<String, Integer> MAX_FALSE_INCORRECT = Map.of("practice", 30, "exam", 16);

  /** Una respuesta de la planilla con el nivel que le daría el docente. */
  record Probe(String statement, String label, String answer, LexicalCorpus.Level expected) { }

  /** Las cuatro preguntas de la planilla, con sus respuestas y una incorrecta por pregunta. */
  static final List<Probe> PROBES = List.of(
      new Probe(Notes.UPDOWN, "PDF copiado", "Igual que UpDownCounter, pero se recopila una vez por"
          + " cada exportación. Podría usarse si no tiene acceso a los cambios continuos, sino solo al"
          + " valor agregado (por ejemplo, el tamaño de la cola actual)", LexicalCorpus.Level.CORRECT),
      new Probe(Notes.UPDOWN, "PDF parafraseado",
          "Igual que UpDownCounter, pero se recopila una vez por cada importacion.",
          LexicalCorpus.Level.PARTIAL),
      new Probe(Notes.UPDOWN, "incorrecta", "Cuenta los errores de la aplicación y nunca puede bajar.",
          LexicalCorpus.Level.INCORRECT),
      new Probe(Notes.STRUCTURED, "PDF copiado", "Los registros estructurados son fáciles de analizar"
          + " y consultar utilizando herramientas de búsqueda y agregación. Por ejemplo, es posible"
          + " buscar todos los registros con nivel \"ERROR\" o filtrar eventos relacionados con un"
          + " usuario específico", LexicalCorpus.Level.CORRECT),
      new Probe(Notes.STRUCTURED, "PDF parafraseado", "Los registros estructurados son logs con formato"
          + " predeterminado y organizado. Cada mensaje se divide en campos con nombres y valores, lo"
          + " que facilita su análisis y consulta.", LexicalCorpus.Level.CORRECT),
      new Probe(Notes.STRUCTURED, "incorrecta", "Son los archivos de configuración del servidor web.",
          LexicalCorpus.Level.INCORRECT),
      new Probe(Notes.LEVELS, "lista completa", "trace, debug, info, warning, error, critical, fatal",
          LexicalCorpus.Level.CORRECT),
      new Probe(Notes.LEVELS, "lista parcial", "debug, info, warning, error, fatal",
          LexicalCorpus.Level.PARTIAL),
      new Probe(Notes.LEVELS, "PDF copiado (qué son, no cuáles)", "Los niveles de log se utilizan"
          + " para clasificar los mensajes de registro según su importancia y gravedad.",
          LexicalCorpus.Level.PARTIAL),
      new Probe(Notes.LEVELS, "incorrecta", "Son los niveles de la base de datos: alto, medio y bajo.",
          LexicalCorpus.Level.INCORRECT),
      new Probe(Notes.GOLDEN, "lista completa", "latencia, tráfico, errores y saturación",
          LexicalCorpus.Level.CORRECT),
      new Probe(Notes.GOLDEN, "PDF copiado (para qué, no cuáles)", "Estas cuatro señales son"
          + " consideradas esenciales porque proporcionan una visión holística del rendimiento y la"
          + " salud de una aplicación en producción", LexicalCorpus.Level.PARTIAL),
      new Probe(Notes.GOLDEN, "PDF parafraseado", "latency, macaco, tasa de errores y saturación.",
          LexicalCorpus.Level.PARTIAL),
      new Probe(Notes.GOLDEN, "incorrecta", "Son las cuatro capas del modelo OSI.",
          LexicalCorpus.Level.INCORRECT));

  /** Cuentas de un material y una variante. */
  record Tally(int total, int agreed, List<String> falseCorrect, List<String> noSupport) { }

  @Test
  void theCleanupsNeverMakeAnIncorrectAnswerCorrectAndFindTheNotesMaterial() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .placeholders(Map.of("existing_data_organization_id", ORGANIZATION.toString()))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(new JdbcTemplate(
          new DriverManagerDataSource(
              postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())));
      TextChunker chunker = new TextChunker(1000, 200, 100);

      Map<UUID, List<RagDocument>> documentsByCohort = new HashMap<>();
      Map<String, UUID> corpusCohorts = new HashMap<>();
      UUID notesCohort;
      UUID pdfCohort = null;
      try (Connection connection = DriverManager.getConnection(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
        for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
          UUID cohort = corpusCohorts.computeIfAbsent(language(question),
              key -> cohort(connection, "acervo-" + key));
          List<ExtractedPage> pages = new ArrayList<>();
          for (int i = 0; i < question.references().size(); i++) {
            pages.add(new ExtractedPage(i + 1, question.references().get(i), null, null, null));
          }
          index(connection, documentsByCohort, cohort, question.id() + ".pdf", pages, null);
        }
        notesCohort = cohort(connection, "apunte");
        index(connection, documentsByCohort, notesCohort, "Apunte_U4_Observabilidad.pdf",
            Notes.observability(), chunker);
        index(connection, documentsByCohort, notesCohort, "Clase_instalacion_Angular.txt",
            List.of(new ExtractedPage(1, Notes.TRANSCRIPT, null, null, null)), chunker);
        index(connection, documentsByCohort, notesCohort, "Resumen_U2_Angular.pdf",
            Notes.angularSummary(), chunker);
        String pdf = System.getProperty(PDF_PROPERTY);
        if (pdf != null && !pdf.isBlank()) {
          pdfCohort = cohort(connection, "pdf");
          List<ExtractedPage> pages = new TikaDocumentExtractionAdapter(2000)
              .extractTextWithPages(Files.readAllBytes(Path.of(pdf))).pages();
          index(connection, documentsByCohort, pdfCohort, "PDF real", pages, chunker);
          index(connection, documentsByCohort, pdfCohort, "Clase_instalacion_Angular.txt",
              List.of(new ExtractedPage(1, Notes.TRANSCRIPT, null, null, null)), chunker);
          index(connection, documentsByCohort, pdfCohort, "Resumen_U2_Angular.pdf",
              Notes.angularSummary(), chunker);
        }
      }

      StringBuilder md = new StringBuilder(4096)
          .append("# Material del corrector sin palabras vacías ni encabezados\n\n")
          .append("Búsqueda por enunciado de punta a punta, top-k ").append(TOP_K)
          .append(", corrigiendo solo con material.\n\n")
          .append("## Acervo léxico (acuerdo / incorrectas como correctas / correctas como")
          .append(" incorrectas / sin material)\n\n| Variante | practice | exam |\n|---|---|---|\n");
      Map<String, Map<String, LexicalCorpusReport.Metrics>> corpus = new LinkedHashMap<>();
      for (Map.Entry<String, OpenAnswerMaterialProperties> variant : VARIANTS.entrySet()) {
        RagStatementMaterialSearch search = search(adapter, documentsByCohort, variant.getValue());
        Map<String, LexicalCorpus.Question> withMaterial = new LinkedHashMap<>();
        for (LexicalCorpus.Question question : LexicalCorpus.questions().values()) {
          List<String> material = search.searchByStatement(
              corpusCohorts.get(language(question)), question.statement(), false);
          withMaterial.put(question.id(), new LexicalCorpus.Question(question.id(), question.set(),
              question.topic(), question.language(), question.statement(), material,
              question.referenceAnswer()));
        }
        Map<String, LexicalCorpusReport.Metrics> bySet = new LinkedHashMap<>();
        bySet.put("practice", LexicalCorpusReport.measure(withMaterial, LexicalCorpus.practice(),
            "practice", LexicalCorpusReport.Scenario.MATERIAL_ONLY));
        bySet.put("exam", LexicalCorpusReport.measure(withMaterial, LexicalCorpus.exam(), "exam",
            LexicalCorpusReport.Scenario.MATERIAL_ONLY));
        corpus.put(variant.getKey(), bySet);
        md.append("| ").append(variant.getKey());
        bySet.values().forEach(metrics -> {
          LexicalCorpusReport.Tally t = metrics.overall();
          md.append(" | ").append(t.agreed()).append('/').append(t.total()).append(" / ")
              .append(t.falseCorrect().size()).append(" / ").append(t.falseIncorrect().size())
              .append(" / ").append(t.noSupport().size());
        });
        md.append(" |\n");
      }

      Map<String, Tally> notes = new LinkedHashMap<>();
      md.append("\n## Apunte sintético con encabezados y material de otro tema\n");
      for (Map.Entry<String, OpenAnswerMaterialProperties> variant : VARIANTS.entrySet()) {
        notes.put(variant.getKey(), probes(md, variant.getKey(),
            search(adapter, documentsByCohort, variant.getValue()), notesCohort));
      }
      if (pdfCohort != null) {
        md.append("\n## PDF real (").append(PDF_PROPERTY).append(")\n");
        for (Map.Entry<String, OpenAnswerMaterialProperties> variant : VARIANTS.entrySet()) {
          probes(md, variant.getKey(), search(adapter, documentsByCohort, variant.getValue()),
              pdfCohort);
        }
      }

      Path target = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent()
          .getParent().resolve("target");
      Files.createDirectories(target);
      Files.writeString(target.resolve("open-answer-material-cleanup.md"), md.toString(),
          StandardCharsets.UTF_8);

      // Lo que no se negocia: ninguna incorrecta sale correcta, en ningún material.
      corpus.get("con las dos limpiezas").values().forEach(metrics ->
          assertThat(metrics.overall().falseCorrect())
              .as("incorrectas como correctas en el acervo (%s)\n%s", metrics.set(), md)
              .isEmpty());
      assertThat(notes.get("con las dos limpiezas").falseCorrect())
          .as("incorrectas como correctas en el apunte\n%s", md).isEmpty();
      // En el acervo no suben las correctas marcadas como incorrectas. El acuerdo puede moverse un
      // caso: con material del tema, una incorrecta que usa los términos pasa a parcial.
      // Registro 2026-11-16: tope fijo y no "antes" de la misma corrida. Con el stemmer nuevo
      // "antes" mejora más que la limpieza en lp-071/lp-072 ("normalization" ya no coincide con
      // "normal" de casualidad), sin que la limpieza empeore nada.
      for (Map.Entry<String, Integer> cap : MAX_FALSE_INCORRECT.entrySet()) {
        assertThat(corpus.get("con las dos limpiezas").get(cap.getKey()).overall().falseIncorrect())
            .as("correctas como incorrectas en el acervo (%s)\n%s", cap.getKey(), md)
            .hasSizeLessThanOrEqualTo(cap.getValue());
      }
      // En el apunte no empeora. Revisión del PR #510: no se exige una mejora estricta, así un
      // ajuste futuro del corrector que empate no rompe el IT sin haber regresión.
      assertThat(notes.get("con las dos limpiezas").agreed())
          .as("acuerdo en el apunte\n%s", md)
          .isGreaterThanOrEqualTo(notes.get("antes").agreed());
    }
  }

  private static Tally probes(StringBuilder md, String label, RagStatementMaterialSearch search,
      UUID cohort) {
    md.append("\n### ").append(label).append("\n\n")
        .append("| Pregunta | Respuesta | Esperado | Sugerido | Términos del material |\n")
        .append("|---|---|---|---|---|\n");
    int agreed = 0;
    List<String> falseCorrect = new ArrayList<>();
    List<String> noSupport = new ArrayList<>();
    for (Probe probe : PROBES) {
      List<String> material = search.searchByStatement(cohort, probe.statement(), false);
      LexicalCorpus.Question question = new LexicalCorpus.Question(probe.statement(), "notes",
          probe.statement(), LexicalCorpus.Language.ES, probe.statement(), material, null);
      LexicalCorpusReport.Suggested suggested = LexicalCorpusReport.suggest(
          question, probe.answer(), LexicalCorpusReport.Scenario.MATERIAL_ONLY);
      String id = probe.statement() + " · " + probe.label();
      if (suggested.name().equals(probe.expected().name())) {
        agreed++;
      }
      if (suggested == LexicalCorpusReport.Suggested.CORRECT
          && probe.expected() == LexicalCorpus.Level.INCORRECT) {
        falseCorrect.add(id);
      }
      if (suggested == LexicalCorpusReport.Suggested.NO_SUPPORT) {
        noSupport.add(id);
      }
      md.append("| ").append(probe.statement()).append(" | ").append(probe.label()).append(" | ")
          .append(probe.expected()).append(" | ").append(suggested).append(" | ")
          .append(LexicalCorpusReport.keyTerms(question)).append(" |\n");
    }
    md.append("\nAcuerdo ").append(agreed).append('/').append(PROBES.size())
        .append(", incorrectas como correctas ").append(falseCorrect.size())
        .append(", sin material ").append(noSupport.size()).append('\n');
    return new Tally(PROBES.size(), agreed, falseCorrect, noSupport);
  }

  private static RagStatementMaterialSearch search(PgLexicalIndexAdapter adapter,
      Map<UUID, List<RagDocument>> documentsByCohort, OpenAnswerMaterialProperties properties) {
    return new RagStatementMaterialSearch(
        cohort -> documentsByCohort.getOrDefault(cohort, List.of()), null, null, adapter, properties);
  }

  private static Map<String, OpenAnswerMaterialProperties> variants() {
    Map<String, OpenAnswerMaterialProperties> variants = new LinkedHashMap<>();
    variants.put("antes", BEFORE);
    variants.put("sin palabras vacías", WITHOUT_STOPWORDS);
    variants.put("con las dos limpiezas", AFTER);
    return variants;
  }

  private static String language(LexicalCorpus.Question question) {
    return String.valueOf(question.language()).toLowerCase(Locale.ROOT);
  }

  // Ids fijos: el desempate de la búsqueda (document_id) depende de ellos, y con ids al azar el
  // acuerdo cambiaba de una corrida a otra. El contenedor es propio, no hay choques.
  private static UUID cohort(Connection connection, String label) {
    UUID cohort = UUID.nameUUIDFromBytes(("cohorte-" + label).getBytes(StandardCharsets.UTF_8));
    try (PreparedStatement statement = connection.prepareStatement(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)")) {
      statement.setObject(1, cohort);
      statement.setObject(2, ORGANIZATION);
      statement.executeUpdate();
    } catch (java.sql.SQLException failure) {
      throw new IllegalStateException("No se pudo registrar la cohorte", failure);
    }
    return cohort;
  }

  // Sin chunker, cada página es un fragmento (el acervo ya viene partido).
  private static void index(Connection connection, Map<UUID, List<RagDocument>> documentsByCohort,
      UUID cohort, String name, List<ExtractedPage> pages, TextChunker chunker) throws Exception {
    UUID document = UUID.nameUUIDFromBytes((cohort + name).getBytes(StandardCharsets.UTF_8));
    List<String> texts = new ArrayList<>();
    List<Integer> pageNumbers = new ArrayList<>();
    if (chunker == null) {
      pages.forEach(page -> {
        texts.add(page.text());
        pageNumbers.add(page.pageNumber());
      });
    } else {
      for (DocumentChunk chunk : chunker.createChunksDetailed(cohort, document, name, pages).chunks()) {
        texts.add(chunk.contentText());
        pageNumbers.add(chunk.pageNumber());
      }
    }
    try (PreparedStatement statement = connection.prepareStatement(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
            + " page_count, chunk_count, active) values (?, ?, ?, 1, ?, ?, true)")) {
      statement.setObject(1, document);
      statement.setObject(2, cohort);
      statement.setString(3, name);
      statement.setInt(4, pages.size());
      statement.setInt(5, texts.size());
      statement.executeUpdate();
    }
    for (int i = 0; i < texts.size(); i++) {
      try (PreparedStatement statement = connection.prepareStatement(
          "insert into llm.rag_chunks (document_id, document_name, page_number, chunk_index,"
              + " content, section_title) values (?, ?, ?, ?, ?, null)")) {
        statement.setObject(1, document);
        statement.setString(2, name);
        statement.setInt(3, pageNumbers.get(i));
        statement.setInt(4, i);
        statement.setString(5, texts.get(i));
        statement.executeUpdate();
      }
    }
    documentsByCohort.computeIfAbsent(cohort, key -> new ArrayList<>()).add(new RagDocument(
        new RagDocument.Identity(document, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(name, 1, pages.size(), texts.size(), ""),
        new RagDocument.Lifecycle(true)));
  }

  /** Apunte sintético de observabilidad, con el encabezado de cátedra en cada página, y el
   * material de otro tema de la misma cohorte. Texto propio, no el apunte real. */
  static final class Notes {

    static final String UPDOWN = "¿Qué hace Asynchronous UpDownCounter?";
    static final String STRUCTURED = "¿Qué son los Registros Estructurados?";
    static final String LEVELS = "¿Cuáles son los Niveles de log?";
    static final String GOLDEN = "¿Cuáles son las Four Golden Signals?";

    static final String TRANSCRIPT = String.join("\n",
        "Bueno, lo que vamos a hacer ahora es instalar Angular. Voy a abrir la terminal y voy a",
        "trabajar dentro de la carpeta del proyecto. Pues lo primero que hay que hacer es instalar",
        "Node. Aquí lo que hace el comando es instalar el CLI. Después voy a la carpeta siguiente,",
        "aquí dentro, y lo que hace es crear el proyecto. Pues vamos a hacer el siguiente paso: voy",
        "a trabajar dentro de la carpeta src. Aquí está el main. Lo que hace Angular es armar todo",
        "dentro de la carpeta. Pues vamos a instalar las dependencias, aquí dentro voy a trabajar",
        "con el siguiente archivo. Hacer esto es lo que hace falta para trabajar con Angular.");

    private Notes() { }

    static List<ExtractedPage> observability() {
      List<String> pages = List.of(
          "Introducción a la observabilidad\nLa observabilidad permite entender el comportamiento"
              + " de un sistema a partir de sus salidas: métricas, registros y trazas. En sistemas"
              + " distribuidos, con microservicios y contenedores, es esencial para detectar"
              + " problemas y optimizar el rendimiento de las aplicaciones.",
          "Four Golden Signals\nGoogle propone cuatro señales doradas para monitorear un servicio:"
              + " la latencia, que mide el tiempo que tarda en responder una solicitud; el tráfico,"
              + " que mide la demanda sobre el sistema; los errores, la tasa de solicitudes que"
              + " fallan; y la saturación, que indica qué tan lleno está el servicio. Estas cuatro"
              + " señales son consideradas esenciales porque proporcionan una visión holística del"
              + " rendimiento y la salud de una aplicación en producción.",
          "Niveles de log\nLos niveles de log se utilizan para clasificar los mensajes de registro"
              + " según su importancia y gravedad. Los niveles habituales son trace, debug, info,"
              + " warning, error, critical y fatal. TRACE y DEBUG dan detalle para el desarrollo;"
              + " INFO informa eventos normales; WARNING advierte situaciones inesperadas; ERROR"
              + " registra fallas; CRITICAL y FATAL indican problemas graves que amenazan la"
              + " integridad del sistema.",
          "Registros estructurados\nLos registros estructurados son logs que siguen un formato"
              + " predeterminado y organizado. Cada mensaje se divide en campos con nombres y"
              + " valores, lo que facilita su análisis y consulta. Los registros estructurados son"
              + " fáciles de analizar y consultar utilizando herramientas de búsqueda y agregación."
              + " Por ejemplo, es posible buscar todos los registros con nivel \"ERROR\" o filtrar"
              + " eventos relacionados con un usuario específico. Los registros desestructurados,"
              + " en cambio, suelen contener texto libre sin formato.",
          "Métricas en OpenTelemetry\nUn Counter es un valor que se acumula con el tiempo y solo"
              + " puede subir. Un UpDownCounter es un valor que se acumula con el tiempo, pero que"
              + " también puede volver a bajar, como la cantidad de elementos en una cola.",
          "Asynchronous UpDownCounter\nIgual que UpDownCounter, pero se recopila una vez por cada"
              + " exportación. Podría usarse si no tiene acceso a los cambios continuos, sino solo"
              + " al valor agregado (por ejemplo, el tamaño de la cola actual). Un Histogram, en"
              + " cambio, agrupa los valores medidos en rangos.",
          "Trazas distribuidas\nUna traza sigue una solicitud a través de los servicios que la"
              + " atienden. Cada tramo, o span, registra una operación con su inicio, su duración y"
              + " sus atributos, y comparte el identificador de la traza con los demás.",
          "Alertas\nLas alertas avisan cuando una métrica supera un umbral. Conviene alertar sobre"
              + " síntomas que afectan al usuario, como la latencia o la tasa de errores, y no sobre"
              + " cada causa posible.");
      List<ExtractedPage> extracted = new ArrayList<>();
      for (int i = 0; i < pages.size(); i++) {
        extracted.add(new ExtractedPage(i + 1, "Programación IV – Back End Material de Estudio - U4"
            + " Pág. " + (i + 1) + "\n" + pages.get(i), null, null, null));
      }
      return extracted;
    }

    static List<ExtractedPage> angularSummary() {
      List<String> pages = List.of(
          "Signals\nUn signal guarda un valor y avisa a quien lo lee cuando cambia. computed deriva"
              + " un valor de otros signals y effect ejecuta una acción cuando cambian.",
          "Formularios con signals\nCada campo del formulario es un signal: se puede leer su valor,"
              + " su estado de validación y si el usuario lo tocó. Los errores de validación se"
              + " muestran junto al campo.",
          "Control flow\n@if, @for y @switch reemplazan a las directivas estructurales. @for exige"
              + " track para identificar cada elemento de la lista.",
          "Inyección de dependencias\ninject() obtiene un servicio dentro del contexto de"
              + " inyección, sin declararlo en el constructor del componente.");
      List<ExtractedPage> extracted = new ArrayList<>();
      for (int i = 0; i < pages.size(); i++) {
        extracted.add(new ExtractedPage(i + 1, "Resumen U2 – Angular moderno · " + (i + 1) + "\n"
            + pages.get(i), null, null, null));
      }
      return extracted;
    }
  }
}
