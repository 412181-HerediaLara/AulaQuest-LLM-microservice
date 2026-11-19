package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Interruptor provisorio hasta que llegue el del docente por curso, que hace
 * otra persona: el mismo valor para todos los cursos, apagado por defecto. Al
 * integrarlo, esta clase pasa a leer el interruptor real. */
@Component
public class DefaultNotebookStudentKeySwitch implements NotebookStudentKeySwitch {
  /** Valor para todos los cursos. */
  private final boolean enabled;

  /** @param enabledParam si el alumno puede usar su key en todos los cursos */
  public DefaultNotebookStudentKeySwitch(
      @Value("${llm.agent.notebook.student-key-default:false}") boolean enabledParam) {
    this.enabled = enabledParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean allows(UUID courseCohortId) {
    return enabled;
  }
}
