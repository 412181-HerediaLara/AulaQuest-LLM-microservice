package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerMaterialSearchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerMaterialProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.StatementSearchWords;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepeatedLines;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

// Vectorial: el enunciado se vectoriza dentro del scope del corrector y el
// curso, así usa el modelo de embeddings del curso (el mismo con el que se
// indexó el material, ADR-027) y cuenta en la cuota del corrector (#240).
/**
 * Material de una pregunta abierta buscado por su enunciado en el RAG de la
 * cohorte. La búsqueda vectorial solo corre si quien llama la permite; la
 * léxica no usa ningún modelo y es el respaldo ante una falla o sin
 * resultados. Nunca recibe la respuesta del alumno.
 */
@Component
@OpenAnswerCorrectionEnabled
public class RagStatementMaterialSearch implements OpenAnswerMaterialSearchPort {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagStatementMaterialSearch.class);

  /** Fragmentos de un documento que alcanzan para reconocer sus encabezados:
   * se repiten en cada página, así que un libro largo no hace falta leerlo. */
  static final int REPEATED_LINES_SAMPLE = 200;

  /** Detector de instrucciones embebidas, también para lo que trae la léxica. */
  private static final UntrustedTextScreen TEXT_SCREEN = new UntrustedTextScreen();

  /** Documentos activos de la cohorte. */
  private final RagActiveDocumentQueryPort documents;

  /** Vectorización por el AI Gateway. */
  private final EmbeddingInvocationService embeddings;

  /** Índice vectorial del RAG. */
  private final VectorStorePort vectorStore;

  /** Índice léxico del RAG. */
  private final LexicalSearchPort lexicalSearch;

  /** Cantidad, pisos y espera de la búsqueda. */
  private final OpenAnswerMaterialProperties properties;

  /** @param documentsParam documentos activos de la cohorte
   * @param embeddingsParam vectorización por el AI Gateway
   * @param vectorStoreParam índice vectorial del RAG
   * @param lexicalSearchParam índice léxico del RAG
   * @param propertiesParam cantidad, pisos y espera de la búsqueda */
  public RagStatementMaterialSearch(
      RagActiveDocumentQueryPort documentsParam,
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam,
      LexicalSearchPort lexicalSearchParam,
      OpenAnswerMaterialProperties propertiesParam) {
    this.documents = documentsParam;
    this.embeddings = embeddingsParam;
    this.vectorStore = vectorStoreParam;
    this.lexicalSearch = lexicalSearchParam;
    this.properties = propertiesParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<String> searchByStatement(
      UUID courseCohortId, String statement, boolean vectorAllowed) {
    if (courseCohortId == null || statement == null || statement.isBlank()) {
      return List.of();
    }
    try {
      List<UUID> active = documents.findActiveByCourse(courseCohortId).stream()
          .map(RagDocument::id)
          .toList();
      if (active.isEmpty()) {
        return List.of();
      }
      // Revisión del PR #510: las líneas repetidas de cada documento se leen una
      // sola vez por corrección, aunque lo traigan las dos búsquedas.
      Map<UUID, Set<String>> repeatedByDocument = new HashMap<>();
      List<String> found = vectorAllowed
          ? vector(courseCohortId, active, statement, repeatedByDocument) : List.of();
      return found.isEmpty()
          ? lexical(courseCohortId, active, statement, repeatedByDocument) : found;
    } catch (RuntimeException failure) {
      // Sin material, la corrección sale igual (NO_SUPPORT): nunca un 500.
      LOG.warn("Búsqueda del material por enunciado no disponible: {}",
          failure.getClass().getSimpleName());
      return List.of();
    }
  }

  private List<String> vector(UUID courseCohortId, List<UUID> active, String statement,
      Map<UUID, Set<String>> repeatedByDocument) {
    var attribution =
        new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, courseCohortId, null);
    try {
      float[] query = AiCallScope.with(attribution, () -> embeddings.embed(statement,
          properties.embeddingTimeout(), attribution, null, ModelFunction.OPEN_ANSWER_GRADER))
          .vector();
      return texts(courseCohortId, vectorStore.searchTopKExcludingSuspects(
          courseCohortId, active, query, properties.topK()), properties.vectorMinScore(),
          repeatedByDocument);
    } catch (RuntimeException failure) {
      // Falla, cuota agotada o modelo sin configurar: queda la léxica, que no
      // cuesta.
      LOG.warn("Búsqueda vectorial por enunciado no disponible, se usa la léxica: {}",
          failure.getClass().getSimpleName());
      return List.of();
    }
  }

  // Con lexicalAnyTerm, cualquier término del enunciado alcanza y se ordena por
  // coincidencia; si no, la búsqueda del tutor, que exige todos. Con
  // lexicalWithoutStopwords, sin las palabras vacías del enunciado.
  private List<String> lexical(UUID courseCohortId, List<UUID> active, String statement,
      Map<UUID, Set<String>> repeatedByDocument) {
    String query = properties.lexicalSearchWithoutStopwords()
        ? StatementSearchWords.of(statement) : statement;
    List<DocumentChunk> found = properties.anyTermLexicalSearch()
        ? lexicalSearch.searchAnyTermTopK(courseCohortId, active, query, properties.topK())
        : lexicalSearch.searchTopK(courseCohortId, active, query, properties.topK());
    // Un resultado nulo es "nada", igual para el log y para el material.
    List<DocumentChunk> chunks = found == null ? List.of() : found;
    // Qué búsqueda corrió y en qué implementación: si una no sobrescribe
    // searchAnyTermTopK, el default exige todos los términos aunque el
    // interruptor esté encendido. getUserClass saltea el proxy CGLIB que Spring
    // arma sobre un @Repository. Sin el enunciado.
    if (LOG.isDebugEnabled()) {
      LOG.debug("Búsqueda léxica por enunciado: {} en {}, {} fragmentos",
          properties.anyTermLexicalSearch() ? "cualquier término" : "todos los términos",
          ClassUtils.getUserClass(lexicalSearch).getSimpleName(), chunks.size());
    }
    return texts(courseCohortId, chunks, properties.lexicalMinScore(), repeatedByDocument);
  }

  // Solo lo que supera el piso, sin las líneas repetidas de su documento, sin
  // instrucciones embebidas y sin repetidos.
  private List<String> texts(UUID courseCohortId, List<DocumentChunk> chunks, double minScore,
      Map<UUID, Set<String>> repeatedByDocument) {
    if (chunks == null) {
      return List.of();
    }
    return chunks.stream()
        .filter(chunk -> chunk.similarityScore() > 0 && chunk.similarityScore() >= minScore)
        .map(chunk -> RepeatedLines.strip(chunk.contentText(),
            repeatedByDocument.computeIfAbsent(chunk.documentId(),
                document -> repeatedLines(courseCohortId, document))))
        .filter(text -> text != null && !text.isBlank())
        .filter(text -> !TEXT_SCREEN.hasEmbeddedInstructions(text))
        .distinct()
        .toList();
  }

  // Encabezados y pies del documento, reconocidos en sus primeros fragmentos.
  // Si no se pueden leer, el material sale como está: limpiar nunca deja una
  // pregunta sin material.
  private Set<String> repeatedLines(UUID courseCohortId, UUID documentId) {
    if (!properties.stripRepeatedLines() || documentId == null) {
      return Set.of();
    }
    try {
      return RepeatedLines.of(
          lexicalSearch.chunkTexts(courseCohortId, documentId, REPEATED_LINES_SAMPLE));
    } catch (RuntimeException failure) {
      LOG.warn("Líneas repetidas del material no disponibles: {}",
          failure.getClass().getSimpleName());
      return Set.of();
    }
  }
}
