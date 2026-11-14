package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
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

  /** Mensaje cuando no queda nada pendiente por mostrar. */
  private static final String NOTHING_MORE_MESSAGE =
      "No hay más para mostrar. Preguntame qué puedo hacer para ver los temas disponibles.";

  /** Longitud máxima de mensaje. */
  private static final int MAX_MESSAGE_LENGTH = 2000;

  /** Ventaja de similitud para dejar la funcionalidad anterior. */
  private static final double FOLLOW_UP_SWITCH_MARGIN = 0.05;

  /** Ciclo de vida de las sesiones. */
  private final HelpChatSessions sessions;

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Embedding de la pregunta. */
  private final HelpQuestionEmbedder embedder;

  /** Resuelve cortesía, «seguir» y la elección de una opción ofrecida. */
  private final HelpPendingResolver pendingResolver;

  /** Ajustes del chat. */
  private final HelpChatSettings settings;

  /** Decide qué funcionalidad contesta la pregunta. */
  private final HelpChatRouter router;

  /**
   * @param sessionsParam ciclo de vida de las sesiones
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param embedderParam embedding de la pregunta
   * @param pendingResolverParam resuelve cortesía, «seguir» y opciones
   * @param settingsParam ajustes del chat
   */
  public HelpChatService(
      HelpChatSessions sessionsParam,
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      HelpQuestionEmbedder embedderParam,
      HelpPendingResolver pendingResolverParam,
      HelpChatSettings settingsParam) {
    this(sessionsParam, chunkRepositoryParam, embedderParam, pendingResolverParam, settingsParam, null);
  }

  /**
   * @param sessionsParam ciclo de vida de las sesiones
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param embedderParam embedding de la pregunta
   * @param pendingResolverParam resuelve cortesía, «seguir» y opciones
   * @param settingsParam ajustes del chat
   * @param guideBuilderParam armador de la guía (null: sin guía)
   */
  @Autowired
  public HelpChatService(
      HelpChatSessions sessionsParam,
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      HelpQuestionEmbedder embedderParam,
      HelpPendingResolver pendingResolverParam,
      HelpChatSettings settingsParam,
      HelpChatGuideBuilder guideBuilderParam) {
    this.router = new HelpChatRouter(chunkRepositoryParam, settingsParam, guideBuilderParam);
    this.sessions = sessionsParam;
    this.chunkRepository = chunkRepositoryParam;
    this.embedder = embedderParam;
    this.pendingResolver = pendingResolverParam;
    this.settings = settingsParam;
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

    HelpChatOutcome outcome = paged(answer(clean, session));
    sessions.recordTurn(session.id(), now, new HelpChatTurn(
        clean, outcome.reply(), outcome.featureNumber(), outcome.options(), outcome.continuation()));
    return new HelpChatResult(session.id(), outcome.reply(), outcome.guide());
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

  private HelpChatOutcome answer(String message, HelpChatSession session) {
    HelpAudience audience = session.audience();
    UUID org = session.organizationId();
    HelpQuestion question = HelpQuestionAnalyzer.analyze(message);

    Optional<HelpChatOutcome> direct = direct(message, question, session);
    if (direct.isPresent()) {
      return direct.get();
    }
    Optional<HelpChatOutcome> typed = router.typedOutcome(message, question, audience, org);
    if (typed.isPresent()) {
      return typed.get();
    }
    boolean followUp = router.isFollowUp(question, session);
    if (followUp && question.topicalWords() == 0) {
      Optional<HelpChatOutcome> stay = router.stay(message, question, session);
      if (stay.isPresent()) {
        return stay.get();
      }
    }
    Optional<float[]> vector = embedder.embed(message, session.userId());
    if (vector.isEmpty()) {
      return new HelpChatOutcome(UNAVAILABLE_MESSAGE, null, session.pendingOptions(), session.pendingContinuation());
    }
    HelpFeatureRanking ranking =
        HelpFeatureRanking.of(chunkRepository.searchTopK(audience, org, vector.get(), settings.topK()));
    boolean relevant = ranking.isRelevant(settings.similarityThreshold());
    boolean switches = relevant && ranking.beatsClearly(session.lastFeatureNumber(), FOLLOW_UP_SWITCH_MARGIN);
    Optional<HelpChatOutcome> previous =
        followUp && !switches ? router.stay(message, question, session) : Optional.empty();
    return previous.isPresent() ? previous.get() : router.routed(message, question, ranking, relevant, session);
  }

  // Respuestas sin buscar en el manual: pendiente, «seguir», índices y cortesía.
  private Optional<HelpChatOutcome> direct(String message, HelpQuestion question, HelpChatSession session) {
    Optional<HelpPendingResolver.Resolved> pending = pendingResolver.resolve(message, session);
    if (pending.isPresent()) {
      HelpPendingResolver.Resolved resolved = pending.get();
      return Optional.of(resolved.continuation() != null
          ? new HelpChatOutcome(resolved.continuation(), null)
          : router.featureOutcome(
              resolved.blocks(), question.withIntent(resolved.intent()), message, session.audience()));
    }
    if (session.pendingContinuation() == null && session.pendingOptions() == null
        && HelpConversationCues.wantsMore(message)) {
      return Optional.of(new HelpChatOutcome(NOTHING_MORE_MESSAGE, null));
    }
    if (HelpQuestionAnalyzer.allAreas(message)) {
      return Optional.of(router.explorationOutcome(null, session.audience(), session.organizationId()));
    }
    // Un saludo no borra lo pendiente: tras «gracias» sigue valiendo «seguir».
    return pendingResolver.courtesy(message).map(courtesy ->
        new HelpChatOutcome(courtesy, null, session.pendingOptions(), session.pendingContinuation()));
  }

  // Parte la respuesta si supera el tope y deja el resto para «seguir».
  private HelpChatOutcome paged(HelpChatOutcome outcome) {
    if (outcome.index()) {
      return outcome;
    }
    HelpPager.Page page = HelpPager.split(outcome.reply(), settings.maxAnswerChars());
    if (page.rest().isEmpty()) {
      return outcome;
    }
    String more = HelpPhrases.pick(outcome.reply(),
        "Hay más. Escribí «seguir» y te cuento el resto.",
        "Todavía hay más para contarte: escribí «seguir» y continúo.");
    return new HelpChatOutcome(
        page.shown() + "\n\n" + more, outcome.featureNumber(), outcome.options(), page.rest());
  }
}
