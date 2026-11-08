package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Chat de ayuda sin IA generativa: busca la funcionalidad del manual
 * y arma la respuesta con una plantilla fija y el texto del manual.
 * Solo el embedding de la pregunta usa un modelo (AI Gateway).
 */
@Service
public class HelpChatService {

  /** Mensaje de abstención. */
  public static final String OUT_OF_SCOPE_MESSAGE =
      "Eso no lo encuentro en el manual de ayuda. Puedo ayudarte con el uso de la plataforma: contame qué"
          + " querés hacer, o pedime «qué puedo hacer» para ver los temas disponibles.";

  /** Mensaje cuando el modelo de embeddings falla o expira. */
  public static final String UNAVAILABLE_MESSAGE =
      "Ahora no puedo buscar en el manual de ayuda. Probá de nuevo en unos instantes.";

  /** Longitud máxima de mensaje. */
  private static final int MAX_MESSAGE_LENGTH = 2000;

  /** Umbral de similitud default. */
  private static final double DEFAULT_SIMILARITY_THRESHOLD = 0.35;

  /** Cantidad de bloques que se piden a la búsqueda vectorial. */
  private static final int DEFAULT_TOP_K = 10;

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

  /** Largo máximo por defecto de una respuesta. */
  private static final int DEFAULT_MAX_ANSWER_CHARS = 600;

  /** Ciclo de vida de las sesiones. */
  private final HelpChatSessions sessions;

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Embedding de la pregunta. */
  private final HelpQuestionEmbedder embedder;

  /** Analizador de la pregunta. */
  private final HelpQuestionAnalyzer analyzer;

  /** Armador de respuestas. */
  private final HelpAnswerComposer composer;

  /** Resuelve cortesía, «seguir» y la elección de una opción ofrecida. */
  private final HelpPendingResolver pendingResolver;

  /** Largo máximo de una respuesta; el resto se ofrece con «seguir». */
  @Value("${llm.help.chat.max-answer-chars:600}")
  private int maxAnswerChars = DEFAULT_MAX_ANSWER_CHARS;

  /** Umbral de similitud. */
  @Value("${llm.help.chat.similarity-threshold:0.35}")
  private double similarityThreshold = DEFAULT_SIMILARITY_THRESHOLD;

  /** Cantidad de bloques recuperados. */
  @Value("${llm.help.chat.top-k:10}")
  private int topK = DEFAULT_TOP_K;

  // Respuesta, funcionalidad a recordar (null conserva la anterior),
  // opciones ofrecidas, resto pendiente de una respuesta larga y si es
  // un índice, que no se corta.
  private record Outcome(
      String reply, String featureNumber, String options, String continuation, boolean index) {

    Outcome(String replyParam, String featureParam) {
      this(replyParam, featureParam, null, null, false);
    }

    Outcome(String replyParam, String featureParam, String optionsParam, String continuationParam) {
      this(replyParam, featureParam, optionsParam, continuationParam, false);
    }
  }

  /**
   * @param sessionsParam ciclo de vida de las sesiones
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param embedderParam embedding de la pregunta
   * @param analyzerParam analizador de la pregunta
   * @param composerParam armador de respuestas
   * @param pendingResolverParam resuelve cortesía, «seguir» y opciones
   */
  public HelpChatService(
      HelpChatSessions sessionsParam,
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      HelpQuestionEmbedder embedderParam,
      HelpQuestionAnalyzer analyzerParam,
      HelpAnswerComposer composerParam,
      HelpPendingResolver pendingResolverParam) {
    this.sessions = sessionsParam;
    this.chunkRepository = chunkRepositoryParam;
    this.embedder = embedderParam;
    this.analyzer = analyzerParam;
    this.composer = composerParam;
    this.pendingResolver = pendingResolverParam;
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
        ? sessions.open(caller, now) : sessions.load(sessionId, caller, now);

    Outcome outcome = paged(answer(clean, session));
    sessions.recordTurn(session.id(), now, new HelpChatTurn(
        clean, outcome.reply(), outcome.featureNumber(), outcome.options(), outcome.continuation()));
    return new HelpChatResult(session.id(), outcome.reply());
  }

  /** Cierra sesión.
   * @param sessionId id de sesión
   * @param organizationId organización del llamador
   * @param userId usuario autenticado
   */
  public void closeSession(UUID sessionId, UUID organizationId, UUID userId) {
    sessions.close(sessionId, organizationId, userId);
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

  private Outcome answer(String message, HelpChatSession session) {
    HelpAudience audience = session.audience();
    UUID org = session.organizationId();
    HelpQuestion question = analyzer.analyze(message);

    Optional<HelpPendingResolver.Resolved> pending = pendingResolver.resolve(message, session);
    if (pending.isPresent()) {
      HelpPendingResolver.Resolved resolved = pending.get();
      return resolved.continuation() != null
          ? new Outcome(resolved.continuation(), null) : featureOutcome(resolved.blocks(), question, message);
    }
    Optional<String> courtesy = pendingResolver.courtesy(message);
    if (courtesy.isPresent()) {
      // Un saludo no borra lo pendiente: tras «gracias» sigue valiendo «seguir».
      return new Outcome(courtesy.get(), null, session.pendingOptions(), session.pendingContinuation());
    }
    Optional<Outcome> typed = typedOutcome(message, question, audience, org);
    if (typed.isPresent()) {
      return typed.get();
    }
    boolean followUp = isFollowUp(question, session);
    if (followUp && question.topicalWords() == 0) {
      Optional<Outcome> stay = stay(message, question, session);
      if (stay.isPresent()) {
        return stay.get();
      }
    }
    Optional<float[]> vector = embedder.embed(message, session.userId());
    if (vector.isEmpty()) {
      return new Outcome(UNAVAILABLE_MESSAGE, null, session.pendingOptions(), session.pendingContinuation());
    }
    HelpFeatureRanking ranking = HelpFeatureRanking.of(chunkRepository.searchTopK(audience, org, vector.get(), topK));
    boolean relevant = ranking.isRelevant(similarityThreshold);
    boolean keepsFeature = followUp && !(relevant && ranking.beatsClearly(session.lastFeatureNumber(), FOLLOW_UP_SWITCH_MARGIN));
    Optional<Outcome> previous = keepsFeature ? stay(message, question, session) : Optional.empty();
    if (previous.isPresent()) {
      return previous.get();
    }
    return routed(message, question, ranking, relevant, session);
  }

  // Parte la respuesta si supera el tope y deja el resto para «seguir».
  private Outcome paged(Outcome outcome) {
    if (outcome.index()) {
      return outcome;
    }
    HelpPager.Page page = HelpPager.split(outcome.reply(), maxAnswerChars);
    if (page.rest().isEmpty()) {
      return outcome;
    }
    String more = HelpPhrases.pick(outcome.reply(),
        "Hay más. Escribí «seguir» y te cuento el resto.",
        "Todavía hay más para contarte: escribí «seguir» y continúo.");
    return new Outcome(
        page.shown() + "\n\n" + more, outcome.featureNumber(), outcome.options(), page.rest());
  }

  // Si la persona escribió un número de funcionalidad que existe, esa es.
  private Optional<Outcome> typedOutcome(String message, HelpQuestion question, HelpAudience audience, UUID org) {
    if (question.featureNumber() == null) {
      return Optional.empty();
    }
    List<HelpManualChunk> typed = chunkRepository.findFeatureBlocks(audience, org, question.featureNumber());
    if (!typed.isEmpty()) {
      return Optional.of(featureOutcome(typed, question, message));
    }
    return question.topicalWords() <= UNKNOWN_FEATURE_MAX_TOPICAL && groupExists(question.featureNumber(), audience, org)
        ? Optional.of(new Outcome(composer.unknownFeature(question.featureNumber()), null)) : Optional.empty();
  }

  // Un decimal suelto («0.35») no es funcionalidad si su grupo no existe.
  private boolean groupExists(String featureNumber, HelpAudience audience, UUID org) {
    int group = Integer.parseInt(featureNumber.substring(0, featureNumber.indexOf('.')));
    return !chunkRepository.listFeatures(audience, org, group).isEmpty();
  }

  private Outcome routed(
      String message, HelpQuestion question, HelpFeatureRanking ranking, boolean relevant, HelpChatSession session) {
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
      return new Outcome(composer.disambiguation(options), null,
          options.stream().map(HelpFeatureRef::featureNumber).collect(Collectors.joining(",")), null);
    }
    List<HelpManualChunk> blocks = chunkRepository.findFeatureBlocks(audience, org, options.get(0).featureNumber());
    return blocks.isEmpty() ? new Outcome(OUT_OF_SCOPE_MESSAGE, null) : featureOutcome(blocks, question, message);
  }

  // Una repregunta pide otro apartado de lo último y casi no nombra un tema.
  private boolean isFollowUp(HelpQuestion question, HelpChatSession session) {
    return session.lastFeatureNumber() != null && question.block() != null && !question.exploration()
        && question.topicalWords() <= FOLLOW_UP_MAX_TOPICAL_WORDS;
  }

  // Responde sobre la funcionalidad anterior; vacío si ya no existe.
  private Optional<Outcome> stay(String message, HelpQuestion question, HelpChatSession session) {
    List<HelpManualChunk> previous = chunkRepository.findFeatureBlocks(
        session.audience(), session.organizationId(), session.lastFeatureNumber());
    return previous.isEmpty() ? Optional.empty() : Optional.of(featureOutcome(previous, question, message));
  }

  private Outcome explorationOutcome(HelpSearchResult best, HelpAudience audience, UUID org) {
    Integer group = best == null ? null : best.section().groupNumber();
    List<HelpFeatureRef> features = chunkRepository.listFeatures(audience, org, group);
    if (features.isEmpty()) {
      return new Outcome(OUT_OF_SCOPE_MESSAGE, null);
    }
    return new Outcome(
        group == null ? composer.groupsIndex(features) : composer.groupIndex(features), null, null, null, true);
  }

  private Outcome featureOutcome(List<HelpManualChunk> blocks, HelpQuestion question, String message) {
    String number = blocks.get(0).section().featureNumber();
    return new Outcome(composer.featureAnswer(blocks, question.block(), message), number);
  }
}
