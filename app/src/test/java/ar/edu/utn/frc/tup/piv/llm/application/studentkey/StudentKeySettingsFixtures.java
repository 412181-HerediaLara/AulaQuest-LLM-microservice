package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Interruptor de las keys de alumnos para los tests que no lo ejercitan. */
public final class StudentKeySettingsFixtures {
  private StudentKeySettingsFixtures() { }

  /** @return un interruptor con la organización prendida y todos los proveedores habilitados */
  public static StudentKeySettingsService allOn() {
    StudentKeySettingsService settings = mock(StudentKeySettingsService.class);
    when(settings.studentKeysOn(any())).thenReturn(true);
    when(settings.providerOn(any(), any())).thenReturn(true);
    when(settings.current(any())).thenReturn(new StudentKeySettingsService.State(true, false, null, null, null, null));
    return settings;
  }

  /** @return un interruptor con la organización apagada */
  public static StudentKeySettingsService allOff() {
    StudentKeySettingsService settings = mock(StudentKeySettingsService.class);
    when(settings.studentKeysOn(any())).thenReturn(false);
    when(settings.current(any())).thenReturn(new StudentKeySettingsService.State(false, false, null, null, null, null));
    return settings;
  }
}
