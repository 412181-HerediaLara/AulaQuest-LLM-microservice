package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class HelpChatTextFixesTest {
  private final HelpManualChunkRepositoryPort chunks = mock(HelpManualChunkRepositoryPort.class);
  private final FixedModelEmbeddingService embedding = mock(FixedModelEmbeddingService.class);
  private final HelpChatService service = new HelpChatService(
      new HelpChatSessions(mock(HelpChatSessionRepositoryPort.class), mock(HelpChatMessageRepositoryPort.class), 30),
      chunks, new HelpQuestionEmbedder(embedding, 8000L), new HelpPendingResolver(chunks),
      new HelpChatSettings(600, 0.35, 10), new HelpChatGuideBuilder(mock(HelpStepImagePort.class), mock(HelpFeatureRoutePort.class)));
  private final HelpChatCaller caller = new HelpChatCaller(UUID.randomUUID(), UUID.randomUUID(), HelpAudience.ADMIN);

  private HelpManualChunk block(HelpBlockType type, String content) {
    return new HelpManualChunk(UUID.randomUUID(), UUID.randomUUID(), 1, 0, content,
        new HelpSectionRef(1, "Cursos", "1.1", "Crear curso", type), null);
  }

  @Test
  void sevenLongStepsStayTogetherWhileOtherLongAnswersArePaged() {
    String steps = IntStream.rangeClosed(1, 7).mapToObj(i -> i + ". " + ("Instrucción extensa para este paso. ".repeat(4)))
        .collect(Collectors.joining("\n"));
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, caller.organizationId(), "1.1"))
        .thenReturn(List.of(block(HelpBlockType.PROCEDIMIENTO, steps),
            block(HelpBlockType.LOGICA, "Descripción extensa sin interrupciones ".repeat(50))));
    String procedure = service.chat(null, "pasos de la 1.1", caller).reply();
    assertThat(procedure).contains("1. Instrucción", "7. Instrucción").doesNotContain("«seguir»");
    String logic = service.chat(null, "qué es la 1.1", caller).reply();
    assertThat(logic).contains("«seguir»");
  }

  @Test
  void areaRequestsListAllGroupsWithoutSearching() {
    when(chunks.listFeatures(HelpAudience.ADMIN, caller.organizationId(), null)).thenReturn(List.of(
        new HelpFeatureRef(1, "Cursos", "1.1", "Crear"),
        new HelpFeatureRef(2, "Alertas", "2.1", "Configurar")));
    for (String message : List.of("cuáles son todas las áreas", "qué áreas hay", "mostrame todas las áreas", "qué temas hay")) {
      assertThat(HelpQuestionAnalyzer.analyze(message).exploration()).isTrue();
      assertThat(service.chat(null, message, caller).reply()).contains("Cursos", "Alertas");
    }
    verify(chunks, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void continueWithoutPendingOffersAnotherQuestionWithoutSearching() {
    assertThat(service.chat(null, "seguir", caller).reply()).contains("No hay más para mostrar", "qué puedo hacer");
    verify(chunks, never()).searchTopK(any(), any(), any(), anyInt());
  }
}
