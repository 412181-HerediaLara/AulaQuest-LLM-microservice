package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSessionNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class HelpChatServiceTest {

  private static final float[] VECTOR = {0.1f, 0.2f};

  private HelpChatSessionRepositoryPort sessionRepository;
  private HelpChatMessageRepositoryPort messageRepository;
  private HelpManualChunkRepositoryPort chunkRepository;
  private FixedModelEmbeddingService embeddingService;
  private HelpChatService chatService;

  private final UUID organizationId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final HelpAudience audience = HelpAudience.ADMIN;
  private final HelpChatCaller caller = new HelpChatCaller(organizationId, userId, audience);

  @BeforeEach
  void setUp() {
    sessionRepository = mock(HelpChatSessionRepositoryPort.class);
    messageRepository = mock(HelpChatMessageRepositoryPort.class);
    chunkRepository = mock(HelpManualChunkRepositoryPort.class);
    embeddingService = mock(FixedModelEmbeddingService.class);
    chatService = new HelpChatService(new HelpChatSessions(sessionRepository, messageRepository, 30), chunkRepository,
        new HelpQuestionEmbedder(embeddingService, 8000L),
        new HelpPendingResolver(chunkRepository), new HelpChatSettings(600, 0.35, 10), new HelpChatGuideBuilder(mock(HelpStepImagePort.class), mock(HelpFeatureRoutePort.class)));
    when(embeddingService.embedQuery(any(), any(Duration.class)))
        .thenReturn(new EmbeddingResult(VECTOR, "fake", "fake-model"));
  }

  private static HelpSectionRef ref(String number, String title, HelpBlockType type) {
    return new HelpSectionRef(12, "Monitoreo", number, title, type);
  }

  private static HelpSearchResult hit(String number, String title, double similarity) {
    return new HelpSearchResult(UUID.randomUUID(), UUID.randomUUID(), 1, 0, "texto",
        ref(number, title, HelpBlockType.LOGICA), similarity);
  }

  private static HelpManualChunk block(String number, String title, HelpBlockType type, String text) {
    return new HelpManualChunk(UUID.randomUUID(), UUID.randomUUID(), 1, type.ordinal(), text,
        ref(number, title, type), null);
  }

  private List<HelpManualChunk> thresholds() {
    return List.of(
        block("12.2", "Configurar umbrales de alerta", HelpBlockType.LOGICA,
            "Propósito y Concepto: Un umbral fija el rango aceptable.\nCondiciones Previas: Rol de administrador."),
        block("12.2", "Configurar umbrales de alerta", HelpBlockType.UBICACION,
            "Ruta de Navegación Exacta: Menú lateral › «Monitoreo»."),
        block("12.2", "Configurar umbrales de alerta", HelpBlockType.PROCEDIMIENTO,
            "1. Tocá «Nuevo umbral».\n2. Elegí el indicador."),
        block("12.2", "Configurar umbrales de alerta", HelpBlockType.ERRORES,
            "«Ya existe un umbral para el indicador…»: editá el existente."));
  }

  private HelpChatSession existing(String lastFeature) {
    Instant now = Instant.now();
    var session = new HelpChatSession(UUID.randomUUID(), organizationId, userId, audience,
        now, now, now.plusSeconds(1800), lastFeature, null, null);
    when(sessionRepository.findByIdAndOrganizationAndUser(session.id(), organizationId, userId))
        .thenReturn(Optional.of(session));
    return session;
  }

  @Test
  void rejectsInvalidMessages() {
    assertThatThrownBy(() -> chatService.chat(null, null, caller))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> chatService.chat(null, "   ", caller))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> chatService.chat(null, "a".repeat(2001), caller))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> chatService.chat(null, "hola", null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void unknownOrForeignSessionIsNotFound() {
    UUID sessionId = UUID.randomUUID();
    when(sessionRepository.findByIdAndOrganizationAndUser(sessionId, organizationId, userId))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> chatService.chat(sessionId, "¿Cómo creo un umbral?", caller))
        .isInstanceOf(HelpChatSessionNotFoundException.class)
        .hasMessageContaining(sessionId.toString());
  }

  @Test
  void sessionOfAnotherAudienceIsNotFound() {
    Instant now = Instant.now();
    var other = new HelpChatSession(UUID.randomUUID(), organizationId, userId, HelpAudience.STUDENT,
        now, now, now.plusSeconds(600), null, null, null);
    when(sessionRepository.findByIdAndOrganizationAndUser(other.id(), organizationId, userId))
        .thenReturn(Optional.of(other));

    assertThatThrownBy(() -> chatService.chat(other.id(), "hola", caller))
        .isInstanceOf(HelpChatSessionNotFoundException.class);
  }

  @Test
  void expiredSessionIsDeletedAndNotFound() {
    Instant past = Instant.now().minusSeconds(3600);
    var expired = new HelpChatSession(UUID.randomUUID(), organizationId, userId, audience,
        past, past, past.plusSeconds(60), null, null, null);
    when(sessionRepository.findByIdAndOrganizationAndUser(expired.id(), organizationId, userId))
        .thenReturn(Optional.of(expired));

    assertThatThrownBy(() -> chatService.chat(expired.id(), "hola", caller))
        .isInstanceOf(HelpChatSessionNotFoundException.class)
        .hasMessageContaining("expirado");
    verify(sessionRepository).deleteByIdAndOrganizationAndUser(expired.id(), organizationId, userId);
  }

  @Test
  void belowThresholdAnswersTheFixedRefusalAndRemembersNothing() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales", 0.20)));

    HelpChatResult result = chatService.chat(null, "¿Quién ganó el partido?", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    verify(sessionRepository).updateActivity(any(), any(), any(), isNull());
    verify(messageRepository, org.mockito.Mockito.times(2)).save(any(HelpChatMessage.class));
  }

  @Test
  void relevantQuestionAnswersWithTheManualTemplateAndRemembersTheFeature() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.80),
            hit("12.3", "Revisar las alertas", 0.40)));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(null, "¿Cómo creo un umbral?", caller);

    assertThat(result.reply())
        .contains("«Configurar umbrales de alerta»")
        .contains("Dónde encontrarlo:\nMenú lateral")
        .contains("Paso a paso:\n1. Tocá «Nuevo umbral».")
        .doesNotContain("Ya existe un umbral");
    verify(sessionRepository).updateActivity(any(), any(), any(), eq("12.2"));
  }

  @Test
  void followUpUsesTheLastFeatureWithoutSearching() {
    HelpChatSession session = existing("12.2");
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(session.id(), "¿Y si me da error?", caller);

    assertThat(result.reply()).contains("Errores comunes, límites y reversibilidad:\n«Ya existe un umbral");
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void typedFeatureNumberSelectsThatFeature() {
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(null, "la 12.2", caller);

    assertThat(result.reply()).contains("«Configurar umbrales de alerta»");
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aTypedFeatureNumberThatDoesNotExistIsSaidClearly() {
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.99")).thenReturn(List.of());
    when(chunkRepository.listFeatures(audience, organizationId, 12))
        .thenReturn(List.of(new HelpFeatureRef(12, "Monitoreo", "12.2", "Umbrales")));

    HelpChatResult result = chatService.chat(null, "mostrame la 12.99", caller);

    assertThat(result.reply()).contains("No encontré la funcionalidad 12.99 en el manual");
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aDecimalOfAGroupThatDoesNotExistIsNotTakenAsAFeatureNumber() {
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "0.35")).thenReturn(List.of());
    when(chunkRepository.listFeatures(audience, organizationId, 0)).thenReturn(List.of());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(null, "¿cómo cambio el umbral a 0.35?", caller);

    assertThat(result.reply()).doesNotContain("No encontré la funcionalidad");
    verify(embeddingService).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aTypedNumberThatDoesNotExistInsideALongQuestionStillSearches() {
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "99.9")).thenReturn(List.of());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(null, "cómo configuro los umbrales de alerta de la versión 99.9", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    verify(embeddingService).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aNewTopicWithOnlySlightlyBetterSimilarityDoesNotStealAFollowUp() {
    HelpChatSession session = existing("12.2");
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("3.1", "Crear un curso", 0.62), hit("12.2", "Configurar umbrales de alerta", 0.60)));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(session.id(), "¿Y qué errores puede dar?", caller);

    assertThat(result.reply()).contains("«Configurar umbrales de alerta»");
  }

  @Test
  void closeCandidatesAreOfferedAsAClarification() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.70),
            hit("12.4", "Enviar una alerta manual", 0.69)));

    HelpChatResult result = chatService.chat(null, "quiero configurar alertas", caller);

    assertThat(result.reply())
        .contains("¿Cuál te interesa?")
        .contains("1) Configurar umbrales de alerta")
        .contains("2) Enviar una alerta manual").doesNotContain("12.4");
    verify(sessionRepository).updateActivity(any(), any(), any(), isNull());
  }

  @Test
  void bestFeatureWithoutBlocksFallsBackToTheRefusal() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales", 0.90)));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(List.of());

    assertThat(chatService.chat(null, "¿cómo creo un umbral?", caller).reply())
        .isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
  }

  @Test
  void explorationListsTheFeaturesOfTheBestGroup() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales", 0.60)));
    when(chunkRepository.listFeatures(audience, organizationId, 12)).thenReturn(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales")));

    HelpChatResult result = chatService.chat(null, "¿Qué puedo hacer en monitoreo?", caller);

    assertThat(result.reply()).contains("En «Monitoreo» podés consultar:")
        .contains("- Consultar el Resumen").contains("- Configurar umbrales");
  }

  @Test
  void genericExplorationListsTheGroups() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());
    when(chunkRepository.listFeatures(audience, organizationId, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(3, "Cursos", "3.1", "Crear un curso")));

    HelpChatResult result = chatService.chat(null, "¿Qué puedo hacer?", caller);

    assertThat(result.reply()).contains("áreas con ayuda disponible").contains("- Cursos")
        .contains("- Monitoreo").doesNotContain("12.").doesNotContain("3.");
  }

  @Test
  void explorationWithoutAnyManualContentRefuses() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());
    when(chunkRepository.listFeatures(audience, organizationId, null)).thenReturn(List.of());

    assertThat(chatService.chat(null, "¿Qué puedo hacer?", caller).reply())
        .isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
  }

  @Test
  void missingEmbeddingAnswersWithTheControlledMessage() {
    when(embeddingService.embedQuery(any(), any(Duration.class))).thenReturn(null);

    assertThat(chatService.chat(null, "¿cómo creo un umbral?", caller).reply())
        .isEqualTo(HelpChatService.UNAVAILABLE_MESSAGE);
    verify(chunkRepository, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void failingEmbeddingAnswersWithTheControlledMessageInsteadOfAnError() {
    when(embeddingService.embedQuery(any(), any(Duration.class))).thenThrow(new IllegalStateException("timeout"));

    assertThat(chatService.chat(null, "¿cómo creo un umbral?", caller).reply())
        .isEqualTo(HelpChatService.UNAVAILABLE_MESSAGE);
  }

  @Test
  void closeSessionDeletesOrFailsWhenMissing() {
    UUID sessionId = UUID.randomUUID();
    when(sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, organizationId, userId)).thenReturn(1);
    chatService.closeSession(sessionId, organizationId, userId);

    when(sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, organizationId, userId)).thenReturn(0);
    assertThatThrownBy(() -> chatService.closeSession(sessionId, organizationId, userId))
        .isInstanceOf(HelpChatSessionNotFoundException.class);
  }

  @Test
  void answerNeverReadsTheHistoryOrCallsAGenerativeModel() {
    ArgumentCaptor<HelpChatMessage> saved = ArgumentCaptor.forClass(HelpChatMessage.class);
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    chatService.chat(null, "¿cómo creo un umbral?", caller);

    verify(messageRepository, org.mockito.Mockito.times(2)).save(saved.capture());
    assertThat(saved.getAllValues()).extracting(HelpChatMessage::role).containsExactly("user", "assistant");
  }

  private List<HelpManualChunk> courses() {
    return List.of(block("3.1", "Crear un curso", HelpBlockType.PROCEDIMIENTO, "1. Tocá «Nuevo curso»."));
  }

  @Test
  void aShortQuestionAboutANewTopicDoesNotStayOnThePreviousFeature() {
    HelpChatSession session = existing("12.2");
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("3.1", "Crear un curso", 0.85)));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "3.1")).thenReturn(courses());

    HelpChatResult result = chatService.chat(session.id(), "¿Cómo creo un curso?", caller);

    assertThat(result.reply()).contains("«Crear un curso»").doesNotContain("umbral");
    verify(sessionRepository).updateActivity(any(), any(), any(), eq("3.1"));
  }

  @Test
  void oneNewWordThatMatchesTheSameFeatureStaysOnIt() {
    HelpChatSession session = existing("12.2");
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.60)));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(session.id(), "¿Cómo lo configuro?", caller);

    assertThat(result.reply()).contains("«Configurar umbrales de alerta»");
  }

  @Test
  void oneNewWordWithNoRelevantMatchStaysOnThePreviousFeature() {
    HelpChatSession session = existing("12.2");
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());

    HelpChatResult result = chatService.chat(session.id(), "¿Cómo lo configuro?", caller);

    assertThat(result.reply()).contains("«Configurar umbrales de alerta»");
  }

  @Test
  void aFollowUpWhoseFeatureNoLongerExistsFallsBackToTheSearch() {
    HelpChatSession session = existing("12.9");
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.9")).thenReturn(List.of());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(session.id(), "¿Y si me da error?", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
  }

  private HelpChatSession pending(String lastFeature, String options, String continuation) {
    Instant now = Instant.now();
    var session = new HelpChatSession(UUID.randomUUID(), organizationId, userId, audience,
        now, now, now.plusSeconds(1800), lastFeature, options, continuation);
    when(sessionRepository.findByIdAndOrganizationAndUser(session.id(), organizationId, userId))
        .thenReturn(Optional.of(session));
    return session;
  }

  @Test
  void aGreetingGetsAFriendlyReplyWithoutSearchingTheManual() {
    HelpChatResult result = chatService.chat(null, "¡Hola!", caller);

    assertThat(result.reply()).isNotBlank().isNotEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void thanksKeepTheLastFeatureSoAFollowUpStillWorks() {
    HelpChatSession session = existing("12.2");

    HelpChatResult result = chatService.chat(session.id(), "muchas gracias", caller);

    assertThat(result.reply()).isNotBlank();
    verify(sessionRepository).updateActivity(any(), any(), any(), isNull());
    verify(sessionRepository).updatePending(session.id(), null, null);
  }

  @Test
  void aLongAnswerIsCutAndTheRestIsSavedForContinue() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.80)));
    String steps = java.util.stream.IntStream.rangeClosed(1, 40)
        .mapToObj(i -> i + ". Hacé el paso número " + i + " con atención.").collect(java.util.stream.Collectors.joining("\n"));
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(List.of(
        block("12.2", "Configurar umbrales de alerta", HelpBlockType.PROCEDIMIENTO, steps)));

    HelpChatResult result = chatService.chat(null, "¿Cómo creo un umbral?", caller);

    assertThat(result.reply()).contains("1. Hacé el paso número 1", "40. Hacé el paso número 40")
        .doesNotContain("«seguir»");
    verify(sessionRepository).updatePending(any(), isNull(), isNull());
  }

  @Test
  void continueShowsTheSavedRestAndClearsItWhenItFits() {
    HelpChatSession session = pending("12.2", null, "39. Último paso.\n40. Fin.");

    HelpChatResult result = chatService.chat(session.id(), "seguir", caller);

    assertThat(result.reply()).isEqualTo("39. Último paso.\n40. Fin.");
    verify(sessionRepository).updatePending(session.id(), null, null);
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void continueWithNothingPendingIsATrivialMessageNotAContinuation() {
    HelpChatSession session = existing(null);
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(session.id(), "seguir", caller);

    assertThat(result.reply()).contains("No hay más para mostrar", "qué puedo hacer");
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aClarificationSavesTheOfferedOptions() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.80),
            hit("12.4", "Enviar una alerta manual", 0.79)));

    HelpChatResult result = chatService.chat(null, "alertas", caller);

    assertThat(result.reply()).contains("1) ").contains("2) ");
    verify(sessionRepository).updatePending(any(), eq("12.2,12.4"), isNull());
  }

  @Test
  void chooseTheOfferedOptionByPosition() {
    HelpChatSession session = pending(null, "12.2,12.4", null);
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.4")).thenReturn(List.of(
        block("12.4", "Enviar una alerta manual", HelpBlockType.PROCEDIMIENTO, "1. Abrí «Alertas».")));

    HelpChatResult second = chatService.chat(session.id(), "la segunda", caller);

    assertThat(second.reply()).contains("«Enviar una alerta manual»");
    verify(sessionRepository).updateActivity(any(), any(), any(), eq("12.4"));
    verify(sessionRepository).updatePending(session.id(), null, null);
    verify(embeddingService, never()).embedQuery(any(), any(Duration.class));
  }

  @Test
  void aClarificationRemembersWhatTheOriginalQuestionAsked() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", "Configurar umbrales de alerta", 0.80),
            hit("12.4", "Enviar una alerta manual", 0.79)));

    chatService.chat(null, "qué errores da alertas", caller);

    verify(sessionRepository).updatePending(any(), eq("12.2,12.4|ERRORES"), isNull());
  }

  @Test
  void pickingAnOptionAnswersOnlyWhatTheOriginalQuestionAsked() {
    HelpChatSession session = pending(null, "12.2,12.4|ERRORES", null);
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.4")).thenReturn(List.of(
        block("12.4", "Enviar una alerta manual", HelpBlockType.PROCEDIMIENTO, "1. Abrí «Alertas»."),
        block("12.4", "Enviar una alerta manual", HelpBlockType.ERRORES, "«Sin permiso»: pedí acceso.")));

    HelpChatResult result = chatService.chat(session.id(), "2", caller);

    assertThat(result.reply()).contains("Sin permiso").doesNotContain("Abrí «Alertas»");
  }

  @Test
  void chooseTheOfferedOptionByName() {
    HelpChatSession session = pending(null, "12.2,12.4", null);
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(thresholds());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.4")).thenReturn(List.of(
        block("12.4", "Enviar una alerta manual", HelpBlockType.PROCEDIMIENTO, "1. Abrí «Alertas».")));

    HelpChatResult result = chatService.chat(session.id(), "la de umbrales", caller);

    assertThat(result.reply()).contains("«Configurar umbrales de alerta»");
  }

  @Test
  void anUnrelatedMessageIgnoresTheOfferedOptionsAndIsTreatedAsANewQuestion() {
    HelpChatSession session = pending(null, "12.2,12.4", null);
    when(chunkRepository.findFeatureBlocks(any(), any(), any())).thenReturn(thresholds());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(session.id(), "¿Quién ganó el partido?", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    verify(sessionRepository).updatePending(session.id(), null, null);
  }

  @Test
  void optionsThatNoLongerExistAreNotOffered() {
    HelpChatSession session = pending(null, "9.9", null);
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "9.9")).thenReturn(List.of());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(session.id(), "la 1", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
  }

  @Test
  void aLongClarificationStillKeepsItsOptionsSoThePickWorks() {
    String longTitle = "Una funcionalidad con un título larguísimo para ocupar mucho lugar en la lista ".repeat(3);
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt()))
        .thenReturn(List.of(hit("12.2", longTitle, 0.80), hit("12.4", longTitle + "bis", 0.79),
            hit("12.5", longTitle + "ter", 0.78)));

    HelpChatResult result = chatService.chat(null, "alertas", caller);

    assertThat(result.reply()).contains("«seguir»");
    verify(sessionRepository).updatePending(any(), eq("12.2,12.4,12.5"), any());
  }

  @Test
  void thanksDoNotLoseAPendingContinuationNorPendingOptions() {
    HelpChatSession session = pending("12.2", "12.2,12.4", "resto de la respuesta");

    chatService.chat(session.id(), "gracias", caller);

    verify(sessionRepository).updatePending(session.id(), "12.2,12.4", "resto de la respuesta");
  }

  @Test
  void ifAnOfferedOptionDisappearedThePositionsAreNotTrustedAndItIsANewQuestion() {
    HelpChatSession session = pending(null, "12.2,12.4,12.5", null);
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.2")).thenReturn(List.of());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.4")).thenReturn(thresholds());
    when(chunkRepository.findFeatureBlocks(audience, organizationId, "12.5")).thenReturn(thresholds());
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(session.id(), "la 2", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
  }

  @Test
  void aRealQuestionThatMentionsTheAssistantIsSearchedNotAnsweredAsIdentity() {
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    HelpChatResult result = chatService.chat(null, "no se que es esto del filtro", caller);

    assertThat(result.reply()).isEqualTo(HelpChatService.OUT_OF_SCOPE_MESSAGE);
    verify(embeddingService).embedQuery(any(), any(Duration.class));
  }

  @Test
  void closeSessionDeletesItAndAForeignOneIsNotFound() {
    UUID id = UUID.randomUUID();
    when(sessionRepository.deleteByIdAndOrganizationAndUser(id, organizationId, userId)).thenReturn(1, 0);

    chatService.closeSession(id, organizationId, userId);
    assertThatThrownBy(() -> chatService.closeSession(id, organizationId, userId))
        .isInstanceOf(HelpChatSessionNotFoundException.class);
  }

  @Test
  void theQuestionEmbeddingIsAttributedToThePlatformAndTheAsker() {
    java.util.concurrent.atomic.AtomicReference<ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution> seen =
        new java.util.concurrent.atomic.AtomicReference<>();
    when(embeddingService.embedQuery(any(), any(Duration.class))).thenAnswer(call -> {
      seen.set(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current());
      return new EmbeddingResult(VECTOR, "fake", "fake-model");
    });
    when(chunkRepository.searchTopK(eq(audience), eq(organizationId), any(), anyInt())).thenReturn(List.of());

    chatService.chat(null, "¿cómo creo un umbral?", caller);

    assertThat(seen.get().domain()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM);
    assertThat(seen.get().userId()).isEqualTo(userId);
  }
}
