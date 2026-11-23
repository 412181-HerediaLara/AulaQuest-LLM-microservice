package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lo que el alumno ve arriba del cuaderno: con qué key responde, cuántas
 * interacciones le quedan y cuándo se restablecen, y sus créditos. */
@Service
public class NotebookStatusService {
  /** Modo que informa el saldo sin bloquear la IA. */
  private static final String OBSERVE = "OBSERVE";

  /** Límites globales del cuaderno. */
  private final NotebookSettings notebook;
  /** Interacciones por curso, alumno y período. */
  private final AgentChatAllowance allowance;
  /** Con qué key responde. */
  private final NotebookKeyResolver keys;
  /** Saldo de créditos del alumno. */
  private final IndividualBudgetService budget;

  /** Saldo cosmético del mismo origen que Mis créditos de IA. */
  private final CreditQueryPort creditQueries;

  /** @param settingsParam límites globales del cuaderno
   * @param allowanceParam interacciones por curso, alumno y período
   * @param keysParam con qué key responde
   * @param budgetParam saldo del ledger
   * @param creditsParam lectura de créditos cosméticos */
  public NotebookStatusService(NotebookSettings settingsParam, AgentChatAllowance allowanceParam,
      NotebookKeyResolver keysParam, IndividualBudgetService budgetParam, CreditQueryPort creditsParam) {
    this.notebook = settingsParam;
    this.allowance = allowanceParam;
    this.keys = keysParam;
    this.budget = budgetParam;
    this.creditQueries = creditsParam;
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
    var ownKey = allowance.usage(courseCohortId, student.delegatedUserId(), Lane.STUDENT_KEY);
    if (key.ownLane()) {
      // Con su key (o eligiéndola aunque falle) no hay límite del curso ni
      // créditos, pero sí el techo diario.
      return new Status(key, ownKey, null, ownKey.limit());
    }
    return new Status(key, allowance.usage(courseCohortId, student.delegatedUserId()),
        credits(courseCohortId, student), ownKey.limit());
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return el tope diario que rige en el curso con la key propia */
  public int studentDailyLimit(UUID courseCohortId, CallerIdentity student) {
    return allowance.usage(courseCohortId, student.delegatedUserId(), Lane.STUDENT_KEY).limit();
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return interacciones que le quedan, o {@code null} si responde con su key */
  public Integer remaining(UUID courseCohortId, CallerIdentity student) {
    if (keys.resolve(courseCohortId, student).ownLane()) {
      return null;
    }
    return allowance.usage(courseCohortId, student.delegatedUserId()).remaining();
  }

  private Credits credits(UUID courseCohortId, CallerIdentity student) {
    var account = CreditReadModel.studentAccount(courseCohortId, student.delegatedUserId());
    var cosmetic = creditQueries.cosmeticAvailableUsd(account);
    if (cosmetic.isPresent()) {
      return new Credits(OBSERVE, wholeCredits(cosmetic.get()));
    }
    var budgetSettings = budget.settings();
    if (budgetSettings.enforces(courseCohortId)) {
      return new Credits("ENFORCE", available(courseCohortId, student));
    }
    if (budgetSettings.mode() == IndividualBudgetSettings.Mode.OBSERVE) {
      return new Credits(OBSERVE, available(courseCohortId, student));
    }
    return new Credits("OFF", null);
  }

  private String available(UUID courseCohortId, CallerIdentity student) {
    BigDecimal usd = budget.mine(courseCohortId, student).balance().availableUsd();
    return wholeCredits(usd);
  }

  private static String wholeCredits(BigDecimal usd) {
    return usd.multiply(CreditPresentationPolicy.FACTOR).setScale(0, RoundingMode.DOWN).toPlainString();
  }

  /** @param key con qué key responde y por qué
   * @param usage interacciones, o {@code null} si responde con la key del alumno
   * @param credits créditos, o {@code null} si responde con la key del alumno
   * @param studentDailyLimit tope diario con la key propia en el curso */
  public record Status(NotebookKeyChoice key, AgentChatAllowance.Usage usage, Credits credits,
      Integer studentDailyLimit) {
    /** Sin el tope con la key propia.
     * @param keyParam con qué key responde y por qué
     * @param usageParam interacciones del carril que rige
     * @param creditsParam créditos, o {@code null} */
    public Status(NotebookKeyChoice keyParam, AgentChatAllowance.Usage usageParam, Credits creditsParam) {
      this(keyParam, usageParam, creditsParam, null);
    }
  }

  /** @param enforcement ENFORCE, OBSERVE u OFF
   * @param availableCredits créditos disponibles, o {@code null} si no se cobran */
  public record Credits(String enforcement, String availableCredits) { }
}
