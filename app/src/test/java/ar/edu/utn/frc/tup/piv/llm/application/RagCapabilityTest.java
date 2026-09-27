package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RagController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorCapabilityAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.PgVectorSchemaCallback;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagHealthIndicator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.sql.Connection;
import java.util.UUID;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** RAG opcional según pgvector: modos de {@code llm.rag.enabled}, health y guardas. */
class RagCapabilityTest {

  private static final String NO_PGVECTOR = "PostgreSQL no tiene la extensión pgvector";

  @Test
  @DisplayName("llm.rag.enabled acepta auto/true/false sin distinguir mayúsculas y rechaza otro valor")
  void parsesTheConfiguredMode() {
    assertThat(RagCapabilityPort.Mode.parse(" Auto ")).isEqualTo(RagCapabilityPort.Mode.AUTO);
    assertThat(RagCapabilityPort.Mode.parse("TRUE")).isEqualTo(RagCapabilityPort.Mode.TRUE);
    assertThat(RagCapabilityPort.Mode.parse("false")).isEqualTo(RagCapabilityPort.Mode.FALSE);
    assertThatThrownBy(() -> RagCapabilityPort.Mode.parse("si"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("auto, true o false");
    assertThatThrownBy(() -> RagCapabilityPort.Mode.parse(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Con llm.rag.enabled=false RAG queda apagado sin consultar la base y arranca igual")
  void falseModeDisablesWithoutTouchingTheDatabase() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var adapter = new PgVectorCapabilityAdapter(jdbc, "false");

    adapter.afterSingletonsInstantiated();

    assertThat(adapter.enabled()).isFalse();
    assertThat(adapter.reason()).contains("llm.rag.enabled=false");
    assertThat(adapter.mode()).isEqualTo(RagCapabilityPort.Mode.FALSE);
    verifyNoInteractions(jdbc);
  }

  @Test
  @DisplayName("Con llm.rag.enabled=auto y la base sin pgvector, arranca con RAG deshabilitado")
  void autoModeWithoutPgvectorStartsDisabled() {
    var adapter = new PgVectorCapabilityAdapter(jdbcWithoutPgvector(), "auto");

    adapter.afterSingletonsInstantiated();

    assertThat(adapter.enabled()).isFalse();
    assertThat(adapter.reason()).contains(NO_PGVECTOR);
  }

  @Test
  @DisplayName("Con llm.rag.enabled=true y la base sin pgvector, el servicio no arranca")
  void trueModeWithoutPgvectorFailsFast() {
    var adapter = new PgVectorCapabilityAdapter(jdbcWithoutPgvector(), "true");

    assertThatThrownBy(adapter::afterSingletonsInstantiated)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llm.rag.enabled=true")
        .hasMessageContaining(NO_PGVECTOR);
  }

  @Test
  @DisplayName("El health de RAG es UP aunque RAG esté apagado, con el motivo en el detalle")
  void healthIsUpWhenDisabled() {
    var disabled = new PgVectorCapabilityAdapter(mock(JdbcTemplate.class), "false");
    var health = new RagHealthIndicator(disabled).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails())
        .containsEntry("enabled", false)
        .containsEntry("mode", "false")
        .containsKey("reason");
    assertThat(new RagHealthIndicator(RagCapabilityPort.alwaysEnabled()).health().getDetails())
        .containsEntry("enabled", true)
        .doesNotContainKey("reason");
  }

  @Test
  @DisplayName("Con RAG apagado el chat corta con RagUnavailableException antes de autorizar el curso")
  void controllerRejectsChatBeforeAnyWork() {
    RagChatService chat = mock(RagChatService.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    RagIngestionService ingestion = mock(RagIngestionService.class);
    var controller =
        new RagController(
            ingestion,
            chat,
            mock(RagGatewayAuthorization.class),
            courses,
            new PgVectorCapabilityAdapter(mock(JdbcTemplate.class), "false"));
    var cohort = UUID.randomUUID();

    assertThatThrownBy(() -> controller.uploadSample(cohort, UUID.randomUUID()))
        .isInstanceOf(RagUnavailableException.class);
    verifyNoInteractions(courses, ingestion, chat);
  }

  @Test
  @DisplayName("Con RAG apagado la consulta del agente devuelve vacío sin generar el embedding")
  void queryReturnsNoContextWhenDisabled() {
    RagDocumentRepository documents = mock(RagDocumentRepository.class);
    EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
    VectorStorePort vectorStore = mock(VectorStorePort.class);
    var service =
        new RagQueryService(
            documents,
            embeddings,
            vectorStore,
            8000L,
            0.3,
            new PgVectorCapabilityAdapter(mock(JdbcTemplate.class), "false"));

    assertThat(service.queryCohortContext(UUID.randomUUID(), "¿qué es un puntero?", 4)).isEmpty();
    verifyNoInteractions(documents, embeddings);
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  @DisplayName("El callback de Flyway solo actúa en afterMigrate y nunca con RAG apagado")
  void callbackSupportsOnlyAfterMigrate() {
    var auto = new PgVectorSchemaCallback("auto");
    assertThat(auto.supports(Event.AFTER_MIGRATE, null)).isTrue();
    assertThat(auto.supports(Event.BEFORE_MIGRATE, null)).isFalse();
    assertThat(auto.canHandleInTransaction(Event.AFTER_MIGRATE, null)).isTrue();
    assertThat(auto.getCallbackName()).isEqualTo("pgvector-schema");
    assertThat(new PgVectorSchemaCallback("false").supports(Event.AFTER_MIGRATE, null)).isFalse();
  }

  /** JdbcTemplate cuya base no tiene la extensión ni la columna (todas las consultas vacías). */
  @SuppressWarnings("unchecked")
  private static JdbcTemplate jdbcWithoutPgvector() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    Connection connection = mock(Connection.class, RETURNS_DEEP_STUBS);
    when(jdbc.execute(any(ConnectionCallback.class)))
        .thenAnswer(
            invocation ->
                invocation.<ConnectionCallback<Object>>getArgument(0).doInConnection(connection));
    return jdbc;
  }
}
