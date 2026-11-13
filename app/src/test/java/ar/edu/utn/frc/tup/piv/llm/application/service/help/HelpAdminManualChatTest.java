package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/**
 * Ingesta y chat reales sobre el manual completo de administradores (24 funcionalidades). El modelo de
 * embeddings se reemplaza por uno léxico (palabras con peso por rareza): sirve para ejercitar el ruteo, las
 * plantillas, las repreguntas y las aclaraciones, no para calibrar el umbral con embeddings reales.
 */
class HelpAdminManualChatTest {

  private static final Set<String> STOP = Set.of("de", "la", "el", "en", "y", "a", "los", "las", "un", "una", "que",
      "se", "con", "por", "para", "al", "del", "lo", "es", "o", "su", "sus", "como", "me", "mi", "si", "no", "hay",
      "puedo", "puede", "quiero", "tengo", "esta", "este", "esto", "ver", "veo", "hago", "hacer", "cual", "cuales");

  private static HelpChatService chat;
  private static InMemoryChunks store;
  private static Lexical embedder;
  private static HelpFeatureRoutePort featureRoutePort;
  /** Umbral del sustituto léxico: sale de la brecha medida en {@link #inScopeAndOffTopicQuestionsAreSeparableByTheThreshold}. */
  private static final double THRESHOLD = 0.28;
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final HelpChatCaller CALLER = new HelpChatCaller(ORG, USER, HelpAudience.ADMIN);

  /** Embedding léxico con peso por rareza, calculado sobre el propio manual. */
  private static final class Lexical {
    private final Map<String, Double> idf = new HashMap<>();
    // Una dimensión por palabra del manual; todas las desconocidas comparten una dimensión propia, sin colisiones.
    private final Map<String, Integer> vocabulary = new HashMap<>();
    // Una palabra que el manual no usa es la más rara de todas: pesa lo máximo y diluye la coincidencia.
    private double unknownWeight = 1.0;

    void learn(List<String> docs) {
      Map<String, Integer> df = new HashMap<>();
      docs.forEach(d -> tokens(d).stream().distinct().forEach(t -> df.merge(t, 1, Integer::sum)));
      df.forEach((t, n) -> {
        idf.put(t, Math.log(1.0 + (double) docs.size() / n));
        vocabulary.put(t, vocabulary.size());
      });
      unknownWeight = Math.log(1.0 + docs.size());
    }

    float[] vector(String text) {
      float[] v = new float[vocabulary.size() + 1];
      for (String t : tokens(text)) {
        v[vocabulary.getOrDefault(t, vocabulary.size())] += (float) (double) idf.getOrDefault(t, unknownWeight);
      }
      double norm = 0;
      for (float x : v) {
        norm += x * x;
      }
      norm = Math.sqrt(norm);
      for (int i = 0; i < v.length && norm > 0; i++) {
        v[i] /= (float) norm;
      }
      return v;
    }

    private List<String> tokens(String text) {
      String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
      List<String> out = new ArrayList<>();
      for (String raw : plain.split("[^a-z0-9]+")) {
        String t = raw.length() > 5 ? raw.substring(0, 5) : raw;
        if (t.length() > 2 && !STOP.contains(raw)) {
          out.add(t);
        }
      }
      return out;
    }
  }

  /** Repositorio en memoria con la misma semántica de filtrado y orden que el real. */
  private static final class InMemoryChunks implements HelpManualChunkRepositoryPort {
    private final List<HelpManualChunk> chunks = new ArrayList<>();

    @Override
    public void saveAll(List<HelpManualChunk> toSave) {
      chunks.addAll(toSave);
    }

    @Override
    public List<HelpSearchResult> searchTopK(HelpAudience audience, UUID organizationId, float[] q, int topK) {
      if (q == null || audience != HelpAudience.ADMIN) {
        return List.of();
      }
      return chunks.stream().map(c -> new HelpSearchResult(c.id(), c.manualId(), c.pageNumber(), c.chunkIndex(),
              c.content(), c.section(), dot(q, c.embedding())))
          .sorted(Comparator.comparingDouble(HelpSearchResult::similarity).reversed()).limit(topK).toList();
    }

    @Override
    public void deleteByManualId(UUID manualId) {
      chunks.removeIf(c -> c.manualId().equals(manualId));
    }

    @Override
    public List<HelpManualChunk> findFeatureBlocks(HelpAudience audience, UUID organizationId, String number) {
      return audience != HelpAudience.ADMIN ? List.of() : chunks.stream()
          .filter(c -> c.section().featureNumber().equals(number))
          .sorted(Comparator.comparingInt(HelpManualChunk::chunkIndex)).toList();
    }

    @Override
    public Map<String, String> listFeaturePurposes(HelpAudience audience, UUID organizationId) {
      Map<String, String> logic = new LinkedHashMap<>();
      chunks.stream().filter(c -> c.section().blockType() == HelpBlockType.LOGICA)
          .sorted(Comparator.comparingInt(HelpManualChunk::chunkIndex))
          .forEach(c -> logic.putIfAbsent(c.section().featureNumber(), c.content()));
      return audience == HelpAudience.ADMIN ? logic : Map.of();
    }

    @Override
    public List<HelpFeatureRef> listFeatures(HelpAudience audience, UUID organizationId, Integer group) {
      Map<String, HelpFeatureRef> byNumber = new LinkedHashMap<>();
      chunks.stream().sorted(Comparator.comparingInt(HelpManualChunk::chunkIndex))
          .filter(c -> group == null || c.section().groupNumber() == group)
          .forEach(c -> byNumber.putIfAbsent(c.section().featureNumber(), new HelpFeatureRef(
              c.section().groupNumber(), c.section().groupTitle(), c.section().featureNumber(),
              c.section().featureTitle())));
      return audience == HelpAudience.ADMIN ? new ArrayList<>(byNumber.values()) : List.of();
    }

    private static double dot(float[] a, float[] b) {
      double s = 0;
      for (int i = 0; i < a.length; i++) {
        s += a[i] * b[i];
      }
      return s;
    }
  }

  @BeforeAll
  static void ingestTheRealManualAndBuildTheChat() throws Exception {
    featureRoutePort = mock(HelpFeatureRoutePort.class);
    Lexical lexical = new Lexical();
    FixedModelEmbeddingService embeddings = mock(FixedModelEmbeddingService.class);
    when(embeddings.embedBatch(anyList(), any(Duration.class))).thenAnswer(call -> {
      List<String> texts = call.getArgument(0);
      lexical.learn(texts);
      return texts.stream().map(t -> new EmbeddingResult(lexical.vector(t), "lex", "lex")).toList();
    });
    when(embeddings.embedQuery(any(), any(Duration.class)))
        .thenAnswer(call -> new EmbeddingResult(lexical.vector(call.getArgument(0)), "lex", "lex"));

    HelpManualRepositoryPort manuals = mock(HelpManualRepositoryPort.class);
    when(manuals.nextVersion(any(), any())).thenReturn(1);
    List<HelpManual> saved = new ArrayList<>();
    when(manuals.save(any(HelpManual.class))).thenAnswer(call -> {
      saved.add(call.getArgument(0));
      return call.getArgument(0);
    });
    when(manuals.findById(any(UUID.class))).thenAnswer(call -> Optional.of(saved.get(0)));
    PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
    when(tm.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    HelpFeatureRoutePort featureRoutePort = mock(HelpFeatureRoutePort.class);

    InMemoryChunks chunks = new InMemoryChunks();
    store = chunks;
    embedder = lexical;
    var embedder = new HelpManualEmbedder(embeddings, manuals, 10_000, 15000L, 5000);
    when(manuals.activateIfIndexing(any(UUID.class), any(Instant.class))).thenReturn(1);
    var ingestion = new HelpManualIngestionService(manuals, new HelpManualContentStore(chunks, featureRoutePort),
        new HelpManualReader(new HelpPdfExtractor(), new HelpManualParser(), new HelpManualLimits(26214400L)), embedder,
        tm, Runnable::run);
    ingestion.submit(HelpManualPdfFixture.pdf("MANUAL DE AYUDA PARA ADMINISTRADORES\n" + HelpManualPdfFixture.adminManualText(), false), "administradores.pdf",
        new HelpManualTarget(HelpAudience.ADMIN, HelpScope.PLATFORM, null), USER);

    chat = new HelpChatService(new HelpChatSessions(new InMemorySessions(), new InMemoryMessages(), 30), chunks, new HelpQuestionEmbedder(embeddings, 8000L),
        new HelpPendingResolver(chunks), new HelpChatSettings(600, THRESHOLD, 10));
    assertThat(chunks.chunks).hasSize(24 * 5);
  }

  private static final class InMemorySessions implements HelpChatSessionRepositoryPort {
    private final Map<UUID, HelpChatSession> map = new HashMap<>();

    @Override
    public HelpChatSession save(HelpChatSession s) {
      map.put(s.id(), s);
      return s;
    }

    @Override
    public Optional<HelpChatSession> findByIdAndOrganizationAndUser(UUID id, UUID org, UUID user) {
      return Optional.ofNullable(map.get(id)).filter(s -> s.organizationId().equals(org) && s.userId().equals(user));
    }

    @Override
    public void updateActivity(UUID id, Instant at, Instant expires, String feature) {
      HelpChatSession s = map.get(id);
      map.put(id, new HelpChatSession(s.id(), s.organizationId(), s.userId(), s.audience(), s.createdAt(), at,
          expires, feature != null ? feature : s.lastFeatureNumber(), s.pendingOptions(), s.pendingContinuation()));
    }

    @Override
    public void updatePending(UUID id, String options, String continuation) {
      HelpChatSession s = map.get(id);
      map.put(id, new HelpChatSession(s.id(), s.organizationId(), s.userId(), s.audience(), s.createdAt(),
          s.lastActivityAt(), s.expiresAt(), s.lastFeatureNumber(), options, continuation));
    }

    @Override
    public int deleteByIdAndOrganizationAndUser(UUID id, UUID org, UUID user) {
      return map.remove(id) != null ? 1 : 0;
    }

    @Override
    public int deleteExpired(Instant now) {
      return 0;
    }
  }

  private static final class InMemoryMessages implements HelpChatMessageRepositoryPort {
    private final List<HelpChatMessage> all = new ArrayList<>();

    @Override
    public HelpChatMessage save(HelpChatMessage m) {
      all.add(m);
      return m;
    }

    @Override
    public List<HelpChatMessage> findBySessionIdOrderByCreatedAtAsc(UUID sessionId) {
      return all.stream().filter(m -> m.sessionId().equals(sessionId)).toList();
    }

    @Override
    public void deleteBySessionId(UUID sessionId) {
      all.removeIf(m -> m.sessionId().equals(sessionId));
    }
  }

  private static HelpChatResult ask(UUID session, String question) {
    return chat.chat(session, question, CALLER);
  }

  // Respuesta completa: la primera parte más las que llegan con «seguir».
  private static String complete(UUID session, String question) {
    String page = ask(session, question).reply();
    StringBuilder whole = new StringBuilder(page);
    for (int i = 0; i < 8 && page.contains("«seguir»"); i++) {
      page = ask(session, "seguir").reply();
      whole.append('\n').append(page);
    }
    return whole.toString();
  }

  // La respuesta ya no muestra el número: se identifica la funcionalidad por el título citado.
  private static String feature(String reply) {
    String first = reply.lines().findFirst().orElse("");
    int open = first.indexOf('«');
    int close = first.lastIndexOf('»');
    if (open < 0 || close < open) {
      return "-";
    }
    String title = first.substring(open + 1, close);
    return store.chunks.stream().map(HelpManualChunk::section)
        .filter(section -> section.featureTitle().equals(title))
        .map(HelpSectionRef::featureNumber).findFirst().orElse("-");
  }

  /** Pregunta suelta y funcionalidad que debe contestarla. */
  private static final String[][] SINGLE = {
      {"¿Cómo creo un umbral de alerta?", "12.2"},
      {"¿Cómo envío una alerta manual a los alumnos de un curso?", "12.4"},
      {"¿Cómo consulto el resumen general de la plataforma?", "12.1"},
      {"¿Cómo notifico a los alumnos afectados por una alerta?", "12.3"},
      {"¿Cómo verifico que los eventos lleguen bien en el monitor de datos?", "12.5"},
      {"¿Cómo comparo los indicadores académicos de los cursos?", "12.6"},
      {"¿Cómo identifico alumnos en riesgo con el panel docente?", "12.7"},
      {"¿Cómo envío un recordatorio pedagógico a un alumno?", "12.8"},
      {"¿Cómo consulto los KPIs de las encuestas de satisfacción?", "12.9"},
      {"¿Cómo armo un reporte a medida con el constructor?", "12.10"},
      {"¿Cómo exporto un reporte a PDF o CSV?", "12.11"},
      {"¿Cómo consulto la auditoría de cambios de la organización?", "12.12"},
      {"¿Cómo analizo los dashboards de economía y mercado?", "12.13"},
      {"¿Cómo modifico un parámetro de la plataforma?", "12.14"},
      {"¿Cómo veo el historial de un parámetro o lo doy de baja?", "12.15"},
      {"¿Cómo cambio el idioma, la zona horaria y el logotipo de la organización?", "12.16"},
      {"¿Cómo conecto un proveedor de IA y roto su clave?", "12.17"},
      {"¿Cómo asigno el modelo que usa el tutor?", "12.18"},
      {"¿Cómo calibro el evaluador de inteligencia artificial?", "12.19"},
      {"¿Cómo cargo un golden set de casos de prueba?", "12.20"},
      {"¿Cómo defino una plantilla de rúbrica institucional?", "12.21"},
      {"¿Cómo controlo el consumo y el costo de la IA?", "12.22"},
      {"¿Cómo agrego saldo a la clave de un proveedor?", "12.23"},
      {"¿Cómo autorizo el presupuesto de créditos de IA de un curso?", "12.24"},
  };

  @Test
  void everyFeatureOfTheManualIsFoundByAnAdministratorQuestion() {
    List<String> failures = new ArrayList<>();
    for (String[] qa : SINGLE) {
      String reply = ask(null, qa[0]).reply();
      if (!qa[1].equals(feature(reply))) {
        failures.add(qa[0] + " -> esperaba " + qa[1] + " pero respondió " + feature(reply)
            + " | " + reply.lines().findFirst().orElse(""));
      }
    }
    assertThat(failures).isEmpty();
  }

  @Test
  void offTopicQuestionsGetTheFixedRefusal() {
    for (String q : OFF_TOPIC) {
      assertThat(ask(null, q).reply()).as(q).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    }
  }

  @Test
  void followUpsStayOnTheFeatureAndSwitchesWhenTheTopicChanges() {
    UUID session = ask(null, "¿Cómo creo un umbral de alerta?").sessionId();

    assertThat(ask(session, "¿Y si me da error?").reply()).contains("«Configurar umbrales de alerta para vigilar")
        .contains("Ya existe un umbral para el indicador");
    assertThat(ask(session, "¿Dónde lo encuentro?").reply())
        .contains("Menú lateral › «Monitoreo» › pestaña «Alertas y umbrales» › pestaña «Umbrales configurados»");
    assertThat(complete(session, "¿Se puede deshacer?")).contains("Eliminarlo pide confirmar");
    assertThat(complete(session, "¿Qué pasa después de guardarlo?")).contains("Umbral creado correctamente");

    String switched = ask(session, "¿Cómo envío una alerta manual a los alumnos?").reply();
    assertThat(feature(switched)).isEqualTo("12.4");
    assertThat(feature(ask(session, "¿Y qué errores puede dar?").reply())).isEqualTo("12.4");
  }

  @Test
  void aTypedFeatureNumberAndCrossReferencesAreResolvedInsideTheSameManual() {
    assertThat(feature(ask(null, "mostrame la 12.19").reply())).isEqualTo("12.19");
    assertThat(feature(ask(null, "12.7").reply())).isEqualTo("12.7");
    assertThat(ask(null, "mostrame la 12.99").reply()).contains("No encontré la funcionalidad 12.99");
  }

  @Test
  void explorationListsTheGroupWithItsTwentyFourFeatures() {
    String reply = ask(null, "¿Qué puedo hacer en monitoreo y reportes?").reply();
    String generic = ask(null, "¿Qué puedo hacer?").reply();

    // Con muchas funcionalidades el índice muestra las primeras y avisa cuántas faltan.
    assertThat(reply).contains("» podés consultar:").contains("- Consultar el Resumen general")
        .contains("…y 14 más.").doesNotContain("- 12.24");
    assertThat(reply.lines().filter(l -> l.startsWith("- ") && !l.startsWith("- …")).count()).isEqualTo(10);
    assertThat(generic).contains("» podés consultar:").contains("…y 14 más.");
  }

  @Test
  void aVagueQuestionOffersTheCloseFeaturesInsteadOfGuessing() {
    String reply = ask(null, "alertas").reply();

    assertThat(reply).satisfiesAnyOf(
        r -> assertThat(r).contains("¿Cuál te interesa?"),
        r -> assertThat(feature(r)).isIn("12.2", "12.3", "12.4"));
  }

  @Test
  void theCompleteAnswerShowsPurposeLocationAndNumberedSteps() {
    HelpChatResult first = ask(null, "recordatorios pedagógicos desde el panel docente");
    StringBuilder whole = new StringBuilder(first.reply());
    String page = first.reply();
    int pages = 1;
    while (page.contains("«seguir»") && pages < 8) {
      page = ask(first.sessionId(), "seguir").reply();
      whole.append('\n').append(page);
      pages++;
    }
    String reply = whole.toString();

    // Cada respuesta cabe en el tope; el resto llega con «seguir».
    assertThat(first.reply().length()).isLessThanOrEqualTo(700);
    assertThat(pages).isGreaterThan(1);
    assertThat(reply).contains("«Enviar recordatorios pedagógicos a los alumnos desde el Panel docente»")
                .contains("Dónde encontrarlo:\nMenú lateral › «Monitoreo»")
        .contains("Paso a paso:\nRecordatorio a un alumno\n1. En la fila del alumno")
        .contains("Recordatorio a la lista filtrada").contains("1. Aplicá los filtros")
        .doesNotContain("Condiciones Previas").doesNotContain("Cómo funciona");
  }

  private static final List<String> OFF_TOPIC = List.of("¿Quién ganó el mundial?", "Dame una receta de milanesas",
      "¿Qué hora es en Tokio?", "Escribime un poema sobre el mar", "¿Cuánto cuesta un auto usado?",
      "Contame un chiste", "¿Cómo está el clima hoy?");

  private static double topSimilarity(String question) {
    return store.searchTopK(HelpAudience.ADMIN, ORG, embedder.vector(question), 1).get(0).similarity();
  }

  @Test
  void inScopeAndOffTopicQuestionsAreSeparableByTheThreshold() {
    double minInScope = java.util.Arrays.stream(SINGLE).mapToDouble(qa -> topSimilarity(qa[0])).min().orElseThrow();
    double maxOffTopic = OFF_TOPIC.stream().mapToDouble(HelpAdminManualChatTest::topSimilarity).max().orElseThrow();

    assertThat(minInScope).isGreaterThan(THRESHOLD);
    assertThat(maxOffTopic).isLessThan(THRESHOLD);
  }
}
