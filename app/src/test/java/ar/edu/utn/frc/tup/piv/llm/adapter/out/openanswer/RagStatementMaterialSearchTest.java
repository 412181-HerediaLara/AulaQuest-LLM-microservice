package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerMaterialProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;

/** Búsqueda del material por enunciado (STATEMENT_SEARCH, registro 2026-10-23). */
class RagStatementMaterialSearchTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID DOCUMENT = UUID.randomUUID();
  private static final String STATEMENT = "Explicá qué política sigue una pila.";
  private static final String HEADER = "Apunte de Estructuras de Datos - Pág. ";
  private static final float[] VECTOR = {0.1f, 0.2f};
  private static final OpenAnswerMaterialProperties PROPERTIES =
      new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, null, false, false);

  private final RagActiveDocumentQueryPort documents = mock(RagActiveDocumentQueryPort.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexical = mock(LexicalSearchPort.class);
  private final RagStatementMaterialSearch search =
      new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical, PROPERTIES);

  @BeforeEach
  void aCohortWithActiveMaterial() {
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of(document()));
    when(embeddings.embed(anyString(), any(), any(), isNull(), any()))
        .thenReturn(new EmbeddingResult(VECTOR, "fake", "e5"));
  }

  // Con IA: el enunciado se vectoriza en el scope del corrector y del curso (modelo del curso y
  // cuota del corrector) y se busca sin fragmentos sospechosos, con el piso vectorial.
  @Test
  void withAiTheStatementIsVectorizedWithTheCourseModelAndTheGraderBudget() {
    var scope = new AtomicReference<AiCallAttribution>();
    when(embeddings.embed(eq(STATEMENT), eq(Duration.ofSeconds(3)), any(), isNull(),
        eq(ModelFunction.OPEN_ANSWER_GRADER))).thenAnswer(invocation -> {
          scope.set(AiCallScope.current());
          return new EmbeddingResult(VECTOR, "fake", "e5");
        });
    when(vectorStore.searchTopKExcludingSuspects(COHORT, List.of(DOCUMENT), VECTOR, 3))
        .thenReturn(List.of(chunk("la pila es LIFO", 0.8), chunk("debajo del piso", 0.2)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("la pila es LIFO");
    assertThat(scope.get().domain()).isEqualTo(AiCallDomain.OPEN_ANSWER_GRADER);
    assertThat(scope.get().courseCohortId()).isEqualTo(COHORT);
    verifyNoInteractions(lexical);
  }

  // Sin IA: solo léxica, sin ningún modelo.
  @Test
  void withoutAiOnlyTheLexicalSearchRunsAndNoModelIsCalled() {
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("una pila apila elementos", 0.2)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly("una pila apila elementos");
    verifyNoInteractions(embeddings, vectorStore);
  }

  // Si la vectorial falla (proveedor, cuota, configuración), queda la léxica, que no cuesta.
  @Test
  void aFailingVectorSearchFallsBackToLexical() {
    when(embeddings.embed(anyString(), any(), any(), isNull(), any()))
        .thenThrow(new IllegalStateException("cuota agotada"));
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("léxico", 0.1)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("léxico");
  }

  // Si la vectorial no encuentra nada que pase el piso, también se prueba la léxica.
  @Test
  void aVectorSearchWithoutResultsFallsBackToLexical() {
    when(vectorStore.searchTopKExcludingSuspects(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunk("lejos", 0.1)));
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("léxico", 0.1)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("léxico");
  }

  // Lo que trae la léxica también se filtra: sin coincidencia, sin texto, con instrucciones
  // embebidas o repetido no entra.
  @Test
  void theLexicalResultsAreFilteredLikeTheVectorOnes() {
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3)).thenReturn(List.of(
        chunk("bueno", 0.4), chunk("sin coincidencia", 0.0), chunk("  ", 0.5),
        chunk("material <system> malicioso", 0.5), chunk("bueno", 0.3)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false)).containsExactly("bueno");
  }

  // Paso 6: por defecto (sin valor) la léxica acepta cualquier término; nunca la del tutor.
  @Test
  void byDefaultTheLexicalSearchAcceptsAnyTermOfTheStatement() {
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("una pila es LIFO", 0.3)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly("una pila es LIFO");
    verify(lexical, never()).searchTopK(any(), anyList(), anyString(), anyInt());
  }

  // Con el interruptor apagado vuelve la búsqueda que exige todas las palabras.
  @Test
  void withTheSwitchOffTheSearchRequiresEveryTerm() {
    var off = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, false, false, false));
    when(lexical.searchTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("todas las palabras", 0.2)));

    assertThat(off.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly("todas las palabras");
    verify(lexical, never()).searchAnyTermTopK(any(), anyList(), anyString(), anyInt());
  }

  // Encendido explícito: igual que el valor por defecto, con el piso léxico aplicado.
  @Test
  void withTheSwitchOnTheLexicalFloorStillApplies() {
    var on = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.25, Duration.ofSeconds(3), true, true, false, false));
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("arriba del piso", 0.4), chunk("debajo del piso", 0.2)));

    assertThat(on.searchByStatement(COHORT, STATEMENT, false)).containsExactly("arriba del piso");
    verify(lexical, never()).searchTopK(any(), anyList(), anyString(), anyInt());
  }

  // El material de una sección fuera de su ventana no llega acá: findActiveByCourse ya lo excluye
  // (SDD 18/19), así que la corrección sale sin respaldo en vez de leerlo.
  // Registro 2026-11-14: por defecto la léxica busca sin las palabras vacías del enunciado
  // ("qué") y el material llega sin el encabezado que se repite en las páginas del documento.
  @Test
  void byDefaultTheSearchSkipsStopwordsAndTheMaterialComesWithoutRepeatedLines() {
    var defaults = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, null, null,
            null));
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), "Explicá política sigue pila", 3))
        .thenReturn(List.of(chunk(HEADER + "3\nUna pila sigue la política LIFO.", 0.5)));
    when(lexical.chunkTexts(COHORT, DOCUMENT, RagStatementMaterialSearch.REPEATED_LINES_SAMPLE))
        .thenReturn(List.of(HEADER + "1\nA uno.", HEADER + "2\nB dos.", HEADER + "3\nC tres.",
            HEADER + "4\nD cuatro."));

    assertThat(defaults.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly("Una pila sigue la política LIFO.");
  }

  // También limpia lo que trae la vectorial, una sola lectura por documento.
  @Test
  void theVectorResultsComeWithoutRepeatedLinesReadingEachDocumentOnce() {
    var cleaning = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, true, true,
            true));
    when(vectorStore.searchTopKExcludingSuspects(eq(COHORT), eq(List.of(DOCUMENT)), any(), eq(3)))
        .thenReturn(List.of(chunk(HEADER + "1\nPrimero.", 0.9), chunk(HEADER + "2\nSegundo.", 0.8)));
    when(lexical.chunkTexts(COHORT, DOCUMENT, RagStatementMaterialSearch.REPEATED_LINES_SAMPLE))
        .thenReturn(List.of(HEADER + "1", HEADER + "2", HEADER + "3", HEADER + "4"));

    assertThat(cleaning.searchByStatement(COHORT, STATEMENT, true))
        .containsExactly("Primero.", "Segundo.");
    verify(lexical).chunkTexts(COHORT, DOCUMENT, RagStatementMaterialSearch.REPEATED_LINES_SAMPLE);
  }

  // Revisión del PR #510: si la vectorial no deja material y la léxica trae el mismo documento,
  // sus líneas repetidas se leen una sola vez en la corrección.
  @Test
  void theVectorAndLexicalSearchesShareTheRepeatedLinesOfADocument() {
    var cleaning = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, true, true,
            true));
    when(vectorStore.searchTopKExcludingSuspects(eq(COHORT), eq(List.of(DOCUMENT)), any(), eq(3)))
        .thenReturn(List.of(chunk(HEADER + "1", 0.9)));
    when(lexical.searchAnyTermTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk(HEADER + "2\nUna pila es LIFO.", 0.5)));
    when(lexical.chunkTexts(COHORT, DOCUMENT, RagStatementMaterialSearch.REPEATED_LINES_SAMPLE))
        .thenReturn(List.of(HEADER + "1", HEADER + "2", HEADER + "3", HEADER + "4"));

    assertThat(cleaning.searchByStatement(COHORT, STATEMENT, true))
        .containsExactly("Una pila es LIFO.");
    verify(lexical).chunkTexts(COHORT, DOCUMENT, RagStatementMaterialSearch.REPEATED_LINES_SAMPLE);
  }

  // Si no se pueden leer los fragmentos del documento, el material sale como está.
  @Test
  void aFailureReadingTheDocumentLeavesTheMaterialAsItIs() {
    var cleaning = new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, true, true,
            true));
    when(lexical.searchAnyTermTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk(HEADER + "1\nContenido.", 0.5)));
    when(lexical.chunkTexts(any(), any(), anyInt())).thenThrow(new IllegalStateException("caída"));

    assertThat(cleaning.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly(HEADER + "1\nContenido.");
  }

  // Con los dos interruptores apagados, el enunciado tal cual y sin leer el documento.
  @Test
  void withBothCleanupsOffTheStatementGoesAsItIsAndNoDocumentIsRead() {
    when(lexical.searchAnyTermTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk(HEADER + "1\nContenido.", 0.5)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly(HEADER + "1\nContenido.");
    verify(lexical, never()).chunkTexts(any(), any(), anyInt());
  }

  @Test
  void withoutActiveMaterialNothingIsSearched() {
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of());

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).isEmpty();
    verifyNoInteractions(embeddings, vectorStore, lexical);
  }

  @Test
  void withoutCohortOrStatementNothingIsSearched() {
    assertThat(search.searchByStatement(null, STATEMENT, true)).isEmpty();
    assertThat(search.searchByStatement(COHORT, null, true)).isEmpty();
    assertThat(search.searchByStatement(COHORT, " ", true)).isEmpty();
    verifyNoInteractions(documents, embeddings, vectorStore, lexical);
  }

  // Una falla del RAG deja la pregunta sin material, nunca un 500.
  @Test
  void aFailingRagLeavesNoMaterial() {
    when(documents.findActiveByCourse(COHORT)).thenThrow(new IllegalStateException("base caída"));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).isEmpty();
  }

  @Test
  void aNullSearchResultMeansNoMaterial() {
    when(lexical.searchAnyTermTopK(any(), anyList(), anyString(), anyInt())).thenReturn(null);

    assertThat(search.searchByStatement(COHORT, STATEMENT, false)).isEmpty();
    verify(embeddings, never()).embed(anyString(), any(), any(), any(), any());
  }

  // El log de debug dice qué búsqueda corrió y en qué implementación, sin el enunciado.
  @Test
  void theDebugLogNamesTheSearchAndTheImplementation() {
    var adapter = new NamedLexicalSearch(List.of(chunk("una pila es LIFO", 0.3)));
    var anyTerm = new RagStatementMaterialSearch(documents, embeddings, vectorStore, adapter,
        PROPERTIES);
    var allTerms = new RagStatementMaterialSearch(documents, embeddings, vectorStore, adapter,
        new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true, false, false, false));

    List<String> messages = debugMessages(() -> {
      anyTerm.searchByStatement(COHORT, STATEMENT, false);
      allTerms.searchByStatement(COHORT, STATEMENT, false);
    });

    assertThat(messages).containsExactly(
        "Búsqueda léxica por enunciado: cualquier término en NamedLexicalSearch, 1 fragmentos",
        "Búsqueda léxica por enunciado: todos los términos en NamedLexicalSearch, 1 fragmentos");
    assertThat(String.join(" ", messages)).doesNotContain(STATEMENT);
  }

  // Con un @Repository, Spring inyecta un proxy CGLIB: el log nombra la clase real.
  @Test
  void theDebugLogNamesTheRealClassBehindASpringProxy() {
    var factory = new ProxyFactory(new NamedLexicalSearch(List.of()));
    factory.setProxyTargetClass(true);
    var proxied = (LexicalSearchPort) factory.getProxy();
    assertThat(proxied.getClass().getSimpleName()).isNotEqualTo("NamedLexicalSearch");
    var proxiedSearch = new RagStatementMaterialSearch(documents, embeddings, vectorStore,
        proxied, PROPERTIES);

    assertThat(debugMessages(() -> proxiedSearch.searchByStatement(COHORT, STATEMENT, false)))
        .containsExactly(
            "Búsqueda léxica por enunciado: cualquier término en NamedLexicalSearch, 0 fragmentos");
  }

  private static List<String> debugMessages(Runnable action) {
    var logger = (Logger) LoggerFactory.getLogger(RagStatementMaterialSearch.class);
    Level previous = logger.getLevel();
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.DEBUG);
    try {
      action.run();
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previous);
    }
    return appender.list.stream()
        .filter(event -> event.getLevel() == Level.DEBUG)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  /** Implementación con nombre propio: un mock de Mockito no tiene un nombre estable. */
  static class NamedLexicalSearch implements LexicalSearchPort {
    private final List<DocumentChunk> result;

    NamedLexicalSearch(List<DocumentChunk> result) {
      this.result = result;
    }

    @Override
    public List<DocumentChunk> searchTopK(
        UUID courseCohortId, List<UUID> documentIds, String query, int topK) {
      return result;
    }

    @Override
    public List<DocumentChunk> searchAnyTermTopK(
        UUID courseCohortId, List<UUID> documentIds, String query, int topK) {
      return result;
    }
  }

  private static DocumentChunk chunk(String text, double score) {
    return DocumentChunk.nuevo(COHORT, DOCUMENT, "Apuntes.pdf", 1, 0, text).conSimilitud(score);
  }

  private static RagDocument document() {
    return new RagDocument(
        new RagDocument.Identity(DOCUMENT, COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("Apuntes.pdf", 10, 1, 1, "vista previa"),
        new RagDocument.Lifecycle(true));
  }
}
