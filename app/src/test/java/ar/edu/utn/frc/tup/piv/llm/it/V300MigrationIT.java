package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V300 sobre datos de antes: los mensajes y la selección sin conversación
 * pasan a una «Conversación general» por alumno y curso, sin perder nada, y el
 * perfil predeterminado del alumno no se toca. */
@DisplayName("V300: la conversación por defecto pasa a ser una conversación más")
class V300MigrationIT {
  private static final String ORGANIZATION = "a0000000-0000-4000-8000-000000000001";

  private static Flyway flyway(PostgreSQLContainer<?> database, String target) {
    var config = Flyway.configure().placeholders(Map.of("existing_data_organization_id", ORGANIZATION))
        .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true);
    return target == null ? config.load() : config.target(target).load();
  }

  @Test
  void looseMessagesAndSelectionsMoveToAGeneralConversationPerStudentAndCourse() {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      flyway(database, "295").migrate();
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(),
          database.getPassword()));
      UUID course = UUID.randomUUID();
      UUID withMessages = UUID.randomUUID();
      UUID onlySelection = UUID.randomUUID();
      UUID withRow = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?::uuid)",
          course, ORGANIZATION);
      for (int i = 0; i < 2; i++) {
        UUID key = UUID.randomUUID();
        jdbc.update("insert into llm.agent_chat_messages (course_cohort_id, learner_id, role, content, request_key,"
            + " created_at) values (?, ?, 'student', 'hola', ?, now() - (? || ' hours')::interval)",
            course, withMessages, key, String.valueOf(10 - i));
        jdbc.update("insert into llm.agent_chat_messages (course_cohort_id, learner_id, role, content, reply_kind,"
            + " request_key, created_at) values (?, ?, 'agent', 'hola', 'small_talk', ?,"
            + " now() - (? || ' hours')::interval)", course, withMessages, key, String.valueOf(10 - i));
      }
      jdbc.update("insert into llm.notebook_conversation_sources (organization_id, course_cohort_id, learner_id,"
          + " own_source_ids) values (?::uuid, ?, ?, '{}')", ORGANIZATION, course, onlySelection);
      jdbc.update("insert into llm.agent_chat_conversations (organization_id, course_cohort_id, learner_id, title)"
          + " values (?::uuid, ?, ?, 'Parcial')", ORGANIZATION, course, withRow);
      jdbc.update("insert into llm.notebook_tutor_profiles (organization_id, course_cohort_id, learner_id, tone,"
          + " teaching_style, depth, answer_length) values (?::uuid, ?, ?, 'FORMAL', 'EXAMPLES', 'BASIC', 'BRIEF')",
          ORGANIZATION, course, withMessages);

      flyway(database, null).migrate();

      assertThat(jdbc.queryForObject("select count(*) from llm.agent_chat_messages where conversation_id is null",
          Integer.class)).isZero();
      assertThat(jdbc.queryForObject("select count(*) from llm.notebook_conversation_sources"
          + " where conversation_id is null", Integer.class)).isZero();
      List<Map<String, Object>> general = jdbc.queryForList("select learner_id, title, organization_id::text as org,"
          + " (select count(*) from llm.agent_chat_messages m where m.conversation_id = c.id) as messages"
          + " from llm.agent_chat_conversations c where course_cohort_id = ? and title = 'Conversación general'"
          + " order by messages desc", course);
      assertThat(general).hasSize(2);
      assertThat(general.get(0)).containsEntry("learner_id", withMessages).containsEntry("messages", 4L)
          .containsEntry("org", ORGANIZATION);
      assertThat(general.get(1)).containsEntry("learner_id", onlySelection).containsEntry("messages", 0L);
      assertThat(jdbc.queryForObject("select count(*) from llm.agent_chat_conversations where learner_id = ?",
          Integer.class, withRow)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select count(*) from llm.notebook_tutor_profiles where learner_id = ?"
          + " and conversation_id is null", Integer.class, withMessages)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select count(*) from llm.agent_chat_conversations where pinned_at is not null",
          Integer.class)).isZero();
    }
  }
}
