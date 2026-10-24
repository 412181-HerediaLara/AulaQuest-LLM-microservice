package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import org.junit.jupiter.api.Test;

/** El filtro de material público se puede apagar por configuración mientras
 * Identity no otorgue los scopes de secciones: apagado, el agente busca en
 * todo el material del curso. */
class AgentMentionServiceConfigTest {
  private final AgentMentionServiceConfig config = new AgentMentionServiceConfig();
  private final RagQueryService ragQuery = mock(RagQueryService.class);
  private final TutorRagContextPort ragContext = mock(TutorRagContextPort.class);
  private final PublicMaterialService publicMaterial = mock(PublicMaterialService.class);

  @Test
  void withTheFilterOnOnlyPublicDocumentsAreCited() {
    AgentMentionService.Retrieval retrieval =
        config.agentMentionRetrieval(ragQuery, ragContext, publicMaterial, true);

    assertThat(retrieval.publicMaterial()).isSameAs(publicMaterial);
    assertThat(retrieval.ragContext()).isSameAs(ragContext);
  }

  @Test
  void withTheFilterOffTheWholeCourseMaterialIsSearched() {
    AgentMentionService.Retrieval retrieval =
        config.agentMentionRetrieval(ragQuery, ragContext, publicMaterial, false);

    assertThat(retrieval.publicMaterial()).isNull();
    assertThat(retrieval.ragQueryService()).isSameAs(ragQuery);
  }
}
