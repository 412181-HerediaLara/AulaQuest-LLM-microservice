package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** Decide qué funcionalidad del manual contesta una pregunta del chat de ayuda. */
final class HelpChatRouter {

  /** Diferencia de similitud bajo la cual hay ambigüedad. */
  private static final double AMBIGUITY_MARGIN = 0.03;

  /** Máximo de funcionalidades ofrecidas al aclarar. */
  private static final int MAX_OPTIONS = 3;

  /** Palabras con tema a lo sumo para dar por pedido solo un número que no existe. */
  private static final int UNKNOWN_FEATURE_MAX_TOPICAL = 2;

  /** Cantidad mínima de candidatas para pedir una aclaración. */
  private static final int MIN_AMBIGUOUS = 2;

  /** Una repregunta nombra a lo sumo una palabra de tema. */
  private static final int FOLLOW_UP_MAX_TOPICAL_WORDS = 1;

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Ajustes del chat. */
  private final HelpChatSettings settings;

  /** Armador de la guía con imágenes; null si no está disponible. */
  private final HelpChatGuideBuilder guideBuilder;

  HelpChatRouter(
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      HelpChatSettings settingsParam,
      HelpChatGuideBuilder guideBuilderParam) {
    this.chunkRepository = chunkRepositoryParam;
    this.settings = settingsParam;
    this.guideBuilder = guideBuilderParam;
  }

  // Si la persona escribió un número de funcionalidad que existe, esa es.
  Optional<HelpChatOutcome> typedOutcome(
      String message, HelpQuestion question, HelpAudience audience, UUID org) {
    if (question.featureNumber() == null) {
      return Optional.empty();
    }
    List<HelpManualChunk> typed = chunkRepository.findFeatureBlocks(audience, org, question.featureNumber());
    if (!typed.isEmpty()) {
      return Optional.of(featureOutcome(typed, question, message, audience));
    }
    boolean onlyTheNumber = question.topicalWords() <= 1;
    boolean unknown = onlyTheNumber
        || question.topicalWords() <= UNKNOWN_FEATURE_MAX_TOPICAL
            && groupExists(question.featureNumber(), audience, org);
    return unknown
        ? Optional.of(new HelpChatOutcome(HelpAnswerComposer.unknownFeature(question.featureNumber()), null))
        : Optional.empty();
  }

  // Un decimal en una frase no es funcionalidad si su grupo no existe.
  private boolean groupExists(String featureNumber, HelpAudience audience, UUID org) {
    int group = Integer.parseInt(featureNumber.substring(0, featureNumber.indexOf('.')));
    return !chunkRepository.listFeatures(audience, org, group).isEmpty();
  }

  HelpChatOutcome routed(
      String message, HelpQuestion question, HelpFeatureRanking ranking, boolean relevant, HelpChatSession session) {
    HelpAudience audience = session.audience();
    UUID org = session.organizationId();
    if (question.exploration()) {
      return explorationOutcome(relevant ? ranking.best() : null, audience, org);
    }
    if (!relevant) {
      return new HelpChatOutcome(HelpChatService.OUT_OF_SCOPE_MESSAGE, null);
    }
    List<HelpFeatureRef> options =
        ranking.closeCandidates(AMBIGUITY_MARGIN, settings.similarityThreshold(), MAX_OPTIONS);
    if (options.size() >= MIN_AMBIGUOUS) {
      return new HelpChatOutcome(HelpAnswerComposer.disambiguation(options), null,
          options.stream().map(HelpFeatureRef::featureNumber).collect(Collectors.joining(","))
              + question.intentSuffix(),
          null);
    }
    List<HelpManualChunk> blocks = chunkRepository.findFeatureBlocks(audience, org, options.get(0).featureNumber());
    return blocks.isEmpty() ? new HelpChatOutcome(HelpChatService.OUT_OF_SCOPE_MESSAGE, null)
        : featureOutcome(blocks, question, message, audience);
  }

  // Una repregunta pide otro apartado de lo último y casi no nombra un tema.
  boolean isFollowUp(HelpQuestion question, HelpChatSession session) {
    return session.lastFeatureNumber() != null && question.block() != null && !question.exploration()
        && question.topicalWords() <= FOLLOW_UP_MAX_TOPICAL_WORDS;
  }

  // Responde sobre la funcionalidad anterior; vacío si ya no existe.
  Optional<HelpChatOutcome> stay(String message, HelpQuestion question, HelpChatSession session) {
    List<HelpManualChunk> previous = chunkRepository.findFeatureBlocks(
        session.audience(), session.organizationId(), session.lastFeatureNumber());
    return previous.isEmpty() ? Optional.empty()
        : Optional.of(featureOutcome(previous, question, message, session.audience()));
  }

  HelpChatOutcome explorationOutcome(HelpSearchResult best, HelpAudience audience, UUID org) {
    Integer group = best == null ? null : best.section().groupNumber();
    List<HelpFeatureRef> features = chunkRepository.listFeatures(audience, org, group);
    if (features.isEmpty()) {
      return new HelpChatOutcome(HelpChatService.OUT_OF_SCOPE_MESSAGE, null);
    }
    return new HelpChatOutcome(
        group == null ? HelpAnswerComposer.groupsIndex(features) : HelpAnswerComposer.groupIndex(features),
        null, null, null, true);
  }

  HelpChatOutcome featureOutcome(
      List<HelpManualChunk> blocks, HelpQuestion question, String message, HelpAudience audience) {
    String number = blocks.get(0).section().featureNumber();
    boolean hasSteps = (question.block() == null || question.block() == HelpBlockType.PROCEDIMIENTO)
        && blocks.stream().anyMatch(block -> block.section().blockType() == HelpBlockType.PROCEDIMIENTO
            && block.content() != null && !block.content().isBlank());
    // La guía viaja solo con el Paso a paso entero, no en continuaciones ni índices.
    HelpChatGuide guide = hasSteps && guideBuilder != null ? guideBuilder.build(audience, blocks).orElse(null) : null;
    return new HelpChatOutcome(HelpAnswerComposer.featureAnswer(blocks, question.block(), message), number,
        null, null, hasSteps, guide);
  }
}
