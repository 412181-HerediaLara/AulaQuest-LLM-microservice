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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Chat de ayuda sin IA generativa: busca la funcionalidad del manual
 * y arma la respuesta con una plantilla fija y el texto del manual.
 * Solo el embedding de la pregunta usa un modelo (AI Gateway).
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

  /** Diferencia de similitud bajo la cual hay ambigüedad. */
  private static final double AMBIGUITY_MARGIN = 0.03;

  /** Máximo de funcionalidades ofrecidas al aclarar. */
  private static final int MAX_OPTIONS = 3;

  /** Ventaja de similitud para dejar la funcionalidad anterior. */
  private static final double FOLLOW_UP_SWITCH_MARGIN = 0.05;

  /** Palabras con tema a lo sumo para dar por pedido solo un número que no existe. */
  private static final int UNKNOWN_FEATURE_MAX_TOPICAL = 2;

  /** Cantidad mínima de candidatas para pedir una aclaración. */
  private static final int MIN_AMBIGUOUS = 2;

  /** Una repregunta nombra a lo sumo una palabra de tema. */
  private static final int FOLLOW_UP_MAX_TOPICAL_WORDS = 1;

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

  // Respuesta elegida y funcionalidad a recordar (null conserva la anterior).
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

    Optional<Outcome> typed = typedOutcome(question, audience, org);
    if (typed.isPresent()) {
      return typed.get();
    }
    boolean followUp = isFollowUp(question, session);
    if (followUp && question.topicalWords() == 0) {
      Optional<Outcome> stay = stay(question, session);
      if (stay.isPresent()) {
        return stay.get();
      }
    }
    HelpFeatureRanking ranking = HelpFeatureRanking.of(search(message, audience, org));
    boolean relevant = ranking.isRelevant(similarityThreshold);
    if (followUp && (!relevant || !ranking.beatsClearly(session.lastFeatureNumber(), FOLLOW_UP_SWITCH_MARGIN))) {
      Optional<Outcome> stay = stay(question, session);
      if (stay.isPresent()) {
        return stay.get();
      }
    }
    return routed(question, ranking, relevant, session);
  }

  // Si la persona escribió un número de funcionalidad que existe, esa es.
  private Optional<Outcome> typedOutcome(HelpQuestion question, HelpAudience audience, UUID org) {
    if (question.featureNumber() == null) {
      return Optional.empty();
    }
    List<HelpManualChunk> typed = chunkRepository.findFeatureBlocks(audience, org, question.featureNumber());
    if (!typed.isEmpty()) {
      return Optional.of(featureOutcome(typed, question));
    }
    return question.topicalWords() <= UNKNOWN_FEATURE_MAX_TOPICAL
        ? Optional.of(new Outcome(composer.unknownFeature(question.featureNumber()), null)) : Optional.empty();
  }

  private Outcome routed(HelpQuestion question, HelpFeatureRanking ranking, boolean relevant, HelpChatSession session) {
    HelpAudience audience = session.audience();
    UUID org = session.organizationId();
    if (question.exploration()) {
      return explorationOutcome(relevant ? ranking.best() : null, audience, org);
    }
    if (!relevant) {
      return new Outcome(OUT_OF_SCOPE_MESSAGE, null);
    }
    List<HelpFeatureRef> options = ranking.closeCandidates(AMBIGUITY_MARGIN, similarityThreshold, MAX_OPTIONS);
    if (options.size() >= MIN_AMBIGUOUS) {
      return new Outcome(composer.disambiguation(options), null);
    }
    List<HelpManualChunk> blocks = chunkRepository.findFeatureBlocks(audience, org, options.get(0).featureNumber());
    return blocks.isEmpty() ? new Outcome(OUT_OF_SCOPE_MESSAGE, null) : featureOutcome(blocks, question);
  }

  // Una repregunta pide otro apartado de lo último y casi no nombra un tema.
  private boolean isFollowUp(HelpQuestion question, HelpChatSession session) {
    return session.lastFeatureNumber() != null && question.block() != null && !question.exploration()
        && question.topicalWords() <= FOLLOW_UP_MAX_TOPICAL_WORDS;
  }

  // Responde sobre la funcionalidad anterior; vacío si ya no existe.
  private Optional<Outcome> stay(HelpQuestion question, HelpChatSession session) {
    List<HelpManualChunk> previous = chunkRepository.findFeatureBlocks(
        session.audience(), session.organizationId(), session.lastFeatureNumber());
    return previous.isEmpty() ? Optional.empty() : Optional.of(featureOutcome(previous, question));
  }

  private List<HelpSearchResult> search(String message, HelpAudience audience, UUID org) {
    EmbeddingResult embedding = embeddingService.embed(message, Duration.ofMillis(embeddingTimeoutMs));
    float[] vector = embedding != null ? embedding.vector() : null;
    return chunkRepository.searchTopK(audience, org, vector, topK);
  }

  private Outcome explorationOutcome(HelpSearchResult best, HelpAudience audience, UUID org) {
    Integer group = best == null ? null : best.section().groupNumber();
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
}
