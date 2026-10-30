package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Failure;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class CalibrationResultOutboxAdapterTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final OffsetDateTime OCCURRED = OffsetDateTime.parse("2026-10-25T08:00:00Z");
  private static final Correlation CORRELATION = new Correlation("req-1", "tp-1");

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CalibrationResultOutboxAdapter adapter =
      new CalibrationResultOutboxAdapter(jdbc, new ObjectMapper(), "llm.events");

  @Test
  void aRunResultCarriesTheOrganizationOfItsCourse() {
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

    boolean inserted =
        adapter.publish(
            new Result(UUID.randomUUID(), COURSE, UUID.randomUUID(), true, BigDecimal.ONE,
                Map.of("design", BigDecimal.ONE), OCCURRED),
            CORRELATION);

    assertThat(inserted).isTrue();
    assertOrganizationOfTheCourse(13);
  }

  @Test
  void aRunFailureCarriesTheOrganizationOfItsCourse() {
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

    boolean inserted =
        adapter.publishFailure(
            new Failure(UUID.randomUUID(), COURSE, UUID.randomUUID(), "TIMEOUT", OCCURRED),
            CORRELATION);

    assertThat(inserted).isFalse();
    assertOrganizationOfTheCourse(12);
  }

  private void assertOrganizationOfTheCourse(int expectedValues) {
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), values.capture());
    assertThat(sql.getValue()).contains("organization_id", "llm.course_organizations");
    assertThat(values.getValue()).hasSize(expectedValues);
    assertThat(values.getValue()[expectedValues - 1]).isEqualTo(COURSE);
  }
}
