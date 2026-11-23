package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiConsumptionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** V335: las llamadas auxiliares de un turno del cuaderno con la key del alumno
 * quedan marcadas y no suman al consumo del curso. */
class AiCallLogStudentKeyTurnIT extends AbstractIntegrationIT {
  @Autowired private AiCallLogPort log;
  @Autowired private AiConsumptionRepository consumption;
  @Autowired private JdbcTemplate jdbc;

  private static AiCallEntry call(AiCallAttribution attribution) {
    return new AiCallEntry(Instant.now(), new AiCallEntry.Call(ModelFunction.TUTOR, "fake", "m"), attribution, null,
        new AiCallEntry.Measure(1, 1, BigDecimal.ONE, 1, "OK", 1), AiCallEntry.Trace.NONE);
  }

  @Test
  void theStudentKeyTurnIsStoredAndLeftOutOfTheCourseConsumption() {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    var courseKeyTurn = new AiCallAttribution(AiCallDomain.AGENT, course, student, null, false);

    log.save(call(courseKeyTurn));
    log.save(call(courseKeyTurn.withStudentKeyTurn(true)));

    assertThat(jdbc.queryForList("select student_key_turn from llm.ai_call_log where course_cohort_id = ?"
        + " order by student_key_turn", Boolean.class, course)).containsExactly(false, true);
    assertThat(consumption.consumedInCourse(course, true)).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(consumption.consumedByUser(course, true).get(student)).isEqualByComparingTo(BigDecimal.ONE);
  }
}
