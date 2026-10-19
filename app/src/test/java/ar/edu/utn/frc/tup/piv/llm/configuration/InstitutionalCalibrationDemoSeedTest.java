package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class InstitutionalCalibrationDemoSeedTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);

  private InstitutionalCalibrationDemoSeed seed() {
    return new InstitutionalCalibrationDemoSeed(jdbc, runs, new ObjectMapper());
  }

  private void familyCount(int count) {
    when(jdbc.queryForObject(contains("golden_set_families"), eq(Integer.class),
        eq(InstitutionalCalibrationDemoSeed.FAMILY_NAME))).thenReturn(count);
  }

  @Test
  void seedsTheDemoGoldenSetAndTheProfileWhenNoneExists() {
    familyCount(0);
    when(runs.profile()).thenReturn(Optional.empty());

    seed().run(null);

    verify(jdbc).update(contains("golden_set_families"), any(UUID.class),
        eq(InstitutionalCalibrationDemoSeed.FAMILY_NAME), any(UUID.class));
    verify(jdbc).update(contains("'PUBLISHED'"), any(UUID.class), any(UUID.class), any(UUID.class));
    verify(jdbc, times(5)).update(contains("golden_set_cases"), any(UUID.class), any(UUID.class),
        any(Integer.class), anyString(), anyString(), anyString());
    verify(runs).profile(any(UUID.class), eq(InstitutionalCalibrationDemoSeed.RUBRIC), any(UUID.class));
  }

  @Test
  void neverOverwritesAnExistingInstitutionalProfile() {
    familyCount(0);
    when(runs.profile()).thenReturn(Optional.of(new CalibrationRunRepository.Profile(
        UUID.randomUUID(), UUID.randomUUID(), Instant.now())));

    seed().run(null);

    verify(runs, never()).profile(any(), any(), any());
  }

  @Test
  void isIdempotentOnceTheDemoFamilyExists() {
    familyCount(1);

    seed().run(null);

    verify(jdbc).queryForList(contains("pg_advisory_xact_lock"), anyString());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
    verify(runs, never()).profile();
  }

  @Test
  void referencesAreTheScoresTheMeasuredModelGave() {
    var cases = InstitutionalCalibrationDemoSeed.DemoCases.all();

    assertThat(cases).extracting(c -> c.scores().get("AUTONOMY")).containsExactly(90, 25, 90, 25, 90);
    assertThat(cases.get(2).scores()).containsEntry("CLARITY", 60);
    assertThat(cases).allSatisfy(c -> assertThat(c.scores()).hasSize(5));
    assertThat(cases.get(4).transcript()).extracting(t -> t.get("role"))
        .containsExactly("STUDENT", "TUTOR", "STUDENT", "STUDENT");
  }

  @Test
  void aSerializationFailureStopsTheSeed() throws JsonProcessingException {
    familyCount(0);
    var json = mock(ObjectMapper.class);
    when(json.writeValueAsString(any())).thenThrow(new JsonProcessingException("roto") { });

    assertThatThrownBy(() -> new InstitutionalCalibrationDemoSeed(jdbc, runs, json).run(null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("semilla demo");
  }
}
