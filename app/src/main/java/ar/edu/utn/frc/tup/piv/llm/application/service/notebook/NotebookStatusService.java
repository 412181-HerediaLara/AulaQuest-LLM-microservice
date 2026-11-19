package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lo que el alumno ve arriba del cuaderno: con qué key responde, cuántas
 * interacciones le quedan y cuándo se restablecen, y sus créditos. */
@Service
public class NotebookStatusService {
  /** Créditos por dólar, como en el resto de la economía. */
  private static final BigDecimal CREDITS_PER_USD = BigDecimal.valueOf(100_000);

  /** Límites globales del cuaderno. */
  private final NotebookSettings notebook;
  /** Interacciones por curso, alumno y período. */
  private final AgentChatAllowance allowance;
  /** Con qué key responde. */
  private final NotebookKeyResolver keys;
  /** Saldo de créditos del alumno. */
  private final IndividualBudgetService budget;

  /** @param settingsParam límites globales del cuaderno
   * @param allowanceParam interacciones por curso, alumno y período
   * @param keysParam con qué key responde
   * @param budgetParam saldo de créditos del alumno */
  public NotebookStatusService(NotebookSettings settingsParam, AgentChatAllowance allowanceParam,
      NotebookKeyResolver keysParam, IndividualBudgetService budgetParam) {
    this.notebook = settingsParam;
    this.allowance = allowanceParam;
    this.keys = keysParam;
    this.budget = budgetParam;
  }

  /** @return límites globales del cuaderno */
  public NotebookSettings settings() {
    return notebook;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return interacciones y créditos, o nada de eso si responde con su key */
  public Status status(UUID courseCohortId, CallerIdentity student) {
    var key = keys.resolve(courseCohortId, student);
    if (key.use() != null) {
      // Con su key no hay límite del curso ni créditos, pero sí el techo diario.
      return new Status(key, allowance.usage(courseCohortId, student.delegatedUserId(), Lane.STUDENT_KEY), null);
    }
    return new Status(key, allowance.usage(courseCohortId, student.delegatedUserId()),
        credits(courseCohortId, student));
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return interacciones que le quedan, o {@code null} si responde con su key */
  public Integer remaining(UUID courseCohortId, CallerIdentity student) {
    if (keys.resolve(courseCohortId, student).use() != null) {
      return null;
    }
    return allowance.usage(courseCohortId, student.delegatedUserId()).remaining();
  }

  private Credits credits(UUID courseCohortId, CallerIdentity student) {
    var budgetSettings = budget.settings();
    if (budgetSettings.enforces(courseCohortId)) {
      return new Credits("ENFORCE", available(courseCohortId, student));
    }
    if (budgetSettings.mode() == IndividualBudgetSettings.Mode.OBSERVE) {
      return new Credits("OBSERVE", available(courseCohortId, student));
    }
    return new Credits("OFF", null);
  }

  private String available(UUID courseCohortId, CallerIdentity student) {
    BigDecimal usd = budget.mine(courseCohortId, student).balance().availableUsd();
    return usd.multiply(CREDITS_PER_USD).setScale(0, RoundingMode.DOWN).toPlainString();
  }

  /** @param key con qué key responde y por qué
   * @param usage interacciones, o {@code null} si responde con la key del alumno
   * @param credits créditos, o {@code null} si responde con la key del alumno */
  public record Status(NotebookKeyChoice key, AgentChatAllowance.Usage usage, Credits credits) { }

  /** @param enforcement ENFORCE, OBSERVE u OFF
   * @param availableCredits créditos disponibles, o {@code null} si no se cobran */
  public record Credits(String enforcement, String availableCredits) { }
}
