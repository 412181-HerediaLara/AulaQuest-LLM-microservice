package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSessionNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Chat de ayuda sin IA generativa: busca la funcionalidad del manual que responde la pregunta y
 * arma la respuesta con una plantilla fija y el texto del manual. Solo el embedding de la pregunta
 * usa un modelo, a través del AI Gateway.
 */
@Service
public class HelpChatService {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpChatService.class);

  /** Mensaje de abstención. */
  public static final String OUT_OF_SCOPE_MESSAGE =
      "Solo puedo ayudarte con consultas sobre el uso y las funcionalidades de la plataforma.";

  /** Longitud máxima de mensaje. */
  private static final int MAX_MESSAGE_LENGTH = 2000;

  /** Umbral de similitud default. */
  private static final double DEFAULT_SIMILARITY_THRESHOLD = 0.35;

  /** Cantidad de bloques que se piden a la búsqueda vectorial. */
  private static final int DEFAULT_TOP_K = 10;

  /** TTL default en minutos. */
  private static final int DEFAULT_SESSION_TTL_MINUTES = 30;

  /** Timeout embeddings default ms. */
  private static final long DEFAULT_EMBEDDING_TIMEOUT_MS = 8000L;

  /** Diferencia de similitud bajo la cual dos funcionalidades se consideran igual de probables. */
  private static final double AMBIGUITY_MARGIN = 0.03;

  /** Máximo de funcionalidades ofrecidas al aclarar. */
  private static final int MAX_OPTIONS = 3;

  /** Una repregunta tiene a lo sumo esta cantidad de palabras. */
  private static final int FOLLOW_UP_MAX_WORDS = 6;

  /** Repositorio de sesiones. */
  private final HelpChatSessionRepositoryPort sessionRepository;

  /** Repositorio de mensajes. */
  private final HelpChatMessageRepositoryPort messageRepository;

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Servicio de embeddings. */
  private final EmbeddingInvocationService embeddingService;

  /** Analizador de la pregunta. */
  private final HelpQuestionAnalyzer analyzer;

  /** Armador de respuestas. */
  private final HelpAnswerComposer composer;

  /** Umbral de similitud. */
  @Value("${llm.help.chat.similarity-threshold:0.35}")
  private double similarityThreshold = DEFAULT_SIMILARITY_THRESHOLD;

  /** Cantidad de bloques recuperados. */
  @Value("${llm.help.chat.top-k:10}")
  private int topK = DEFAULT_TOP_K;

  /** TTL sesión. */
  @Value("${llm.help.chat.session-ttl-minutes:30}")
  private int sessionTtlMinutes = DEFAULT_SESSION_TTL_MINUTES;

  /** Timeout embeddings. */
  @Value("${llm.help.chat.embedding-timeout-ms:8000}")
  private long embeddingTimeoutMs = DEFAULT_EMBEDDING_TIMEOUT_MS;

  /** Respuesta elegida y funcionalidad a recordar (null conserva la anterior). */
  private record Outcome(String reply, String featureNumber) {
  }

  /**
   * @param sessionRepositoryParam repositorio de sesiones
   * @param messageRepositoryParam repositorio de mensajes
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param embeddingServiceParam servicio de embeddings
   * @param analyzerParam analizador de la pregunta
   * @param composerParam armador de respuestas
   */
  public HelpChatService(
      HelpChatSessionRepositoryPort sessionRepositoryParam,
      HelpChatMessageRepositoryPort messageRepositoryParam,
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      EmbeddingInvocationService embeddingServiceParam,
      HelpQuestionAnalyzer analyzerParam,
      HelpAnswerComposer composerParam) {
    this.sessionRepository = sessionRepositoryParam;
    this.messageRepository = messageRepositoryParam;
    this.chunkRepository = chunkRepositoryParam;
    this.embeddingService = embeddingServiceParam;
    this.analyzer = analyzerParam;
    this.composer = composerParam;
  }

  /**
   * Atiende un turno de chat.
   *
   * @param sessionId sesión existente o null
   * @param message mensaje del usuario
   * @param caller organización, usuario y audiencia
   * @return respuesta del asistente
   */
  public HelpChatResult chat(
      UUID sessionId,
      String message,
      HelpChatCaller caller) {
    Objects.requireNonNull(caller, "caller es obligatorio");
    Objects.requireNonNull(caller.organizationId(), "organizationId es obligatorio");
    Objects.requireNonNull(caller.userId(), "userId es obligatorio");
    Objects.requireNonNull(caller.audience(), "audience es obligatoria");
    String clean = validate(message);

    Instant now = Instant.now();
    HelpChatSession session = sessionId == null
        ? openSession(caller, now) : loadSession(sessionId, caller, now);

    Outcome outcome = answer(clean, session);
    messageRepository.save(HelpChatMessage.user(session.id(), clean));
    messageRepository.save(HelpChatMessage.assistant(session.id(), outcome.reply()));
    sessionRepository.updateActivity(
        session.id(), now, now.plus(Duration.ofMinutes(sessionTtlMinutes)), outcome.featureNumber());
    return new HelpChatResult(session.id(), outcome.reply());
  }

  /** Cierra sesión.
   * @param sessionId id de sesión
   * @param organizationId organización del llamador
   * @param userId usuario autenticado
   */
  public void closeSession(UUID sessionId, UUID organizationId, UUID userId) {
    int deleted = sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, organizationId, userId);
    if (deleted == 0) {
      throw new HelpChatSessionNotFoundException(sessionId);
    }
    LOG.info("Sesión cerrada [sessionId={}]", sessionId);
  }

  private String validate(String message) {
    if (message == null || message.isBlank()) {
      throw new IllegalArgumentException("El mensaje no puede estar vacío");
    }
    String clean = message.trim();
    if (clean.length() > MAX_MESSAGE_LENGTH) {
      throw new IllegalArgumentException(
          "El mensaje supera la longitud máxima de " + MAX_MESSAGE_LENGTH + " caracteres");
    }
    return clean;
  }

  private HelpChatSession openSession(HelpChatCaller caller, Instant now) {
    HelpChatSession session = new HelpChatSession(
        UUID.randomUUID(), caller.organizationId(), caller.userId(), caller.audience(),
        now, now, now.plus(Duration.ofMinutes(sessionTtlMinutes)), null);
    sessionRepository.save(session);
    return session;
  }

  private HelpChatSession loadSession(UUID sessionId, HelpChatCaller caller, Instant now) {
    HelpChatSession session = sessionRepository
        .findByIdAndOrganizationAndUser(sessionId, caller.organizationId(), caller.userId())
        .orElseThrow(() -> new HelpChatSessionNotFoundException(sessionId));
    if (session.isExpired(now)) {
      sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, caller.organizationId(), caller.userId());
      throw new HelpChatSessionNotFoundException("La sesión ha expirado: " + sessionId);
    }
    return session;
  }

  private Outcome answer(String message, HelpChatSession session) {
    HelpAudience audience = session.audience();
    UUID org = session.organizationId();
    HelpQuestion question = analyzer.analyze(message);

    if (question.featureNumber() != null) {
      List<HelpManualChunk> typed = chunkRepository.findFeatureBlocks(audience, org, question.featureNumber());
      if (!typed.isEmpty()) {
        return featureOutcome(typed, question);
      }
    }
    if (session.lastFeatureNumber() != null && question.block() != null
        && question.wordCount() <= FOLLOW_UP_MAX_WORDS && !question.exploration()) {
      List<HelpManualChunk> previous = chunkRepository.findFeatureBlocks(audience, org, session.lastFeatureNumber());
      if (!previous.isEmpty()) {
        return featureOutcome(previous, question);
      }
    }
    List<HelpSearchResult> hits = search(message, audience, org);
    Map<String, Double> scores = scoreByFeature(hits);
    boolean relevant = !scores.isEmpty() && scores.values().iterator().next() >= similarityThreshold;
    if (question.exploration()) {
      return explorationOutcome(relevant ? hits : List.of(), audience, org);
    }
    if (!relevant) {
      return new Outcome(OUT_OF_SCOPE_MESSAGE, null);
    }
    return semanticOutcome(question, hits, scores, audience, org);
  }

  private List<HelpSearchResult> search(String message, HelpAudience audience, UUID org) {
    EmbeddingResult embedding = embeddingService.embed(message, Duration.ofMillis(embeddingTimeoutMs));
    float[] vector = embedding != null ? embedding.vector() : null;
    return chunkRepository.searchTopK(audience, org, vector, topK);
  }

  /** Mejor similitud de cada funcionalidad, de mayor a menor. */
  private Map<String, Double> scoreByFeature(List<HelpSearchResult> hits) {
    Map<String, Double> best = new LinkedHashMap<>();
    for (HelpSearchResult hit : hits) {
      best.merge(hit.section().featureNumber(), hit.similarity(), Math::max);
    }
    return best.entrySet().stream()
        .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
        .collect(LinkedHashMap::new, (map, e) -> map.put(e.getKey(), e.getValue()), Map::putAll);
  }

  private Outcome semanticOutcome(
      HelpQuestion question, List<HelpSearchResult> hits, Map<String, Double> scores,
      HelpAudience audience, UUID org) {
    List<String> ranked = new ArrayList<>(scores.keySet());
    double top = scores.get(ranked.get(0));
    List<String> close = ranked.stream()
        .filter(number -> number.equals(ranked.get(0)) || (top - scores.get(number) <= AMBIGUITY_MARGIN
            && scores.get(number) >= similarityThreshold))
        .limit(MAX_OPTIONS).toList();
    if (close.size() > 1) {
      List<HelpFeatureRef> options = close.stream().map(number -> refOf(hits, number)).toList();
      return new Outcome(composer.disambiguation(options), null);
    }
    List<HelpManualChunk> blocks = chunkRepository.findFeatureBlocks(audience, org, ranked.get(0));
    return blocks.isEmpty() ? new Outcome(OUT_OF_SCOPE_MESSAGE, null) : featureOutcome(blocks, question);
  }

  private Outcome explorationOutcome(List<HelpSearchResult> hits, HelpAudience audience, UUID org) {
    Integer group = hits.isEmpty() ? null : hits.get(0).section().groupNumber();
    List<HelpFeatureRef> features = chunkRepository.listFeatures(audience, org, group);
    if (features.isEmpty()) {
      return new Outcome(OUT_OF_SCOPE_MESSAGE, null);
    }
    return new Outcome(group == null ? composer.groupsIndex(features) : composer.groupIndex(features), null);
  }

  private Outcome featureOutcome(List<HelpManualChunk> blocks, HelpQuestion question) {
    String number = blocks.get(0).section().featureNumber();
    return new Outcome(composer.featureAnswer(blocks, question.block()), number);
  }

  private HelpFeatureRef refOf(List<HelpSearchResult> hits, String featureNumber) {
    return hits.stream()
        .filter(hit -> hit.section().featureNumber().equals(featureNumber))
        .findFirst()
        .map(hit -> new HelpFeatureRef(
            hit.section().groupNumber(), hit.section().groupTitle(), featureNumber, hit.section().featureTitle()))
        .orElseThrow();
  }
}
