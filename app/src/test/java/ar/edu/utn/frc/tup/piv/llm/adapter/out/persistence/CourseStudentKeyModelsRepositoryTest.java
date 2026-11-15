package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** La prioridad de cada modelo fijado es independiente por proveedor y función. */
class CourseStudentKeyModelsRepositoryTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  @Test
  void saveNumbersThePositionWithinEachProviderAndFunction() {
    RecordingJdbcTemplate jdbc = new RecordingJdbcTemplate();
    CourseStudentKeyPolicyRepository repository = new CourseStudentKeyPolicyRepository(jdbc);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID gemini = UUID.randomUUID();
    UUID tutor = UUID.randomUUID();

    repository.save(new Policy(ORGANIZATION, COURSE, "STUDENT_ONLY", "SYSTEM_ONLY", List.of(),
        ACTOR, Instant.parse("2026-11-14T12:00:00Z"), List.of(
        new FunctionPin("openai", "code_agent", first, "model-a"),
        new FunctionPin("openai", "code_agent", second, "model-b"),
        new FunctionPin("gemini", "code_agent", gemini, "model-g"),
        new FunctionPin("openai", "tutor", tutor, "model-t"))));

    List<Object> positions = jdbc.statements.stream()
        .filter(statement -> statement.sql().contains("insert into llm.course_student_key_model("))
        .map(statement -> statement.arguments().get(6)).toList();

    assertThat(positions).containsExactly((short) 0, (short) 1, (short) 0, (short) 0);
  }

  private record Statement(String sql, List<Object> arguments) { }

  private static final class RecordingJdbcTemplate extends JdbcTemplate {
    private final List<Statement> statements = new ArrayList<>();

    @Override
    public int update(String sql, Object... args) {
      statements.add(new Statement(sql, args == null ? List.of() : Arrays.asList(args)));
      return 1;
    }
  }
}
