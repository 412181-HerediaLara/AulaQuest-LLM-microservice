package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Cerrojo de caracterización del comportamiento actual de {@link RecalibrationScheduler} antes de
 * que la Fase 7 (paquete 2) introduzca política durable y reloj inyectable. Fija lo observado hoy:
 * disparo por cron fijo, delegación directa al trigger y ausencia de {@code Clock} o política.
 * No pertenece al alcance de D-86..D-94: sólo documenta el baseline previo al refactor.
 */
class RecalibrationSchedulerCharacterizationTest {
  /** Cron fijo observado hoy: placeholder de propiedad, sin política durable. */
  private static final String OBSERVED_CRON = "${llm.calibrations.monthly-cron:0 0 3 * * *}";

  @Test
  void monthlyEnqueuesDueRecalibrationsExactlyOnce() {
    var trigger = mock(RecalibrationScheduler.RecalibrationTrigger.class);

    new RecalibrationScheduler(trigger).monthly();

    verify(trigger, times(1)).enqueueMonthlyDue();
    verifyNoMoreInteractions(trigger);
  }

  @Test
  void modelDeploymentChangedDelegatesTheSameDeploymentIdExactlyOnce() {
    var trigger = mock(RecalibrationScheduler.RecalibrationTrigger.class);
    UUID deploymentId = UUID.randomUUID();

    new RecalibrationScheduler(trigger).modelDeploymentChanged(deploymentId);

    verify(trigger, times(1)).enqueueForModelChange(deploymentId);
    verifyNoMoreInteractions(trigger);
  }

  @Test
  void monthlyIsCronScheduledWithASingleTriggerDependencyAndNoClockOrPolicy() throws Exception {
    Scheduled scheduled = RecalibrationScheduler.class.getMethod("monthly").getAnnotation(Scheduled.class);
    assertThat(scheduled).as("el disparo mensual depende del cron fijo").isNotNull();
    assertThat(scheduled.cron()).isEqualTo(OBSERVED_CRON);

    Constructor<?>[] constructors = RecalibrationScheduler.class.getDeclaredConstructors();
    assertThat(constructors).as("una sola forma de construcción").hasSize(1);
    assertThat(constructors[0].getParameterTypes())
        .as("hoy sólo depende del trigger; no hay Clock ni política")
        .containsExactly(RecalibrationScheduler.RecalibrationTrigger.class);

    assertThat(Arrays.stream(RecalibrationScheduler.class.getDeclaredFields()).map(f -> f.getType().getName()))
        .as("sin reloj ni política en el comportamiento actual")
        .noneMatch(name -> name.equals(java.time.Clock.class.getName()) || name.endsWith("Policy"));
  }
}
