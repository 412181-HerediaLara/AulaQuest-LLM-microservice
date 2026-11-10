package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.InstitutionalGoldenSetSeedRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InstitutionalCalibrationDemoSeedTest {
  private final InstitutionalGoldenSetSeedRepository goldenSets =
      mock(InstitutionalGoldenSetSeedRepository.class);
  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);

  private InstitutionalCalibrationDemoSeed seed() {
    return new InstitutionalCalibrationDemoSeed(goldenSets, runs, new ObjectMapper(), TestOrganization.ID);
  }

  private void familyExists(boolean exists) {
    when(goldenSets.platformFamilyExists(TestOrganization.ID, InstitutionalCalibrationDemoSeed.FAMILY_NAME))
        .thenReturn(exists);
  }

  @Test
  void seedsTheDemoGoldenSetAndTheProfileWhenNoneExists() {
    familyExists(false);
    when(goldenSets.createPublishedPlatformFamily(any(), any(), any(), any()))
        .thenReturn(UUID.randomUUID());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());

    seed().run(null);

    verify(goldenSets).lockSeeding(anyString());
    verify(goldenSets).createPublishedPlatformFamily(eq(TestOrganization.ID),
        eq(InstitutionalCalibrationDemoSeed.FAMILY_NAME), any(UUID.class), any());
    verify(runs).profile(eq(TestOrganization.ID), any(UUID.class), eq(InstitutionalCalibrationDemoSeed.RUBRIC),
        any(UUID.class));
  }

  @Test
  void neverOverwritesAnExistingInstitutionalProfile() {
    familyExists(false);
    when(goldenSets.createPublishedPlatformFamily(any(), any(), any(), any()))
        .thenReturn(UUID.randomUUID());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(new CalibrationRunRepository.Profile(
        UUID.randomUUID(), UUID.randomUUID(), Instant.now())));

    seed().run(null);

    verify(runs, never()).profile(any(), any(), any(), any());
  }

  @Test
  void isIdempotentOnceTheDemoFamilyExists() {
    familyExists(true);

    seed().run(null);

    verify(goldenSets).lockSeeding(anyString());
    verify(goldenSets, never()).createPublishedPlatformFamily(any(), any(), any(), any());
    verify(runs, never()).profile(any());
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
    familyExists(false);
    var json = mock(ObjectMapper.class);
    when(json.writeValueAsString(any())).thenThrow(new JsonProcessingException("roto") { });

    assertThatThrownBy(() -> new InstitutionalCalibrationDemoSeed(goldenSets, runs, json, TestOrganization.ID).run(null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("semilla demo");
  }
}
