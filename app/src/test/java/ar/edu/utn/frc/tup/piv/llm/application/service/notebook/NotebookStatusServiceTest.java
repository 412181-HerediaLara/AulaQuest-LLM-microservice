package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Arriba del cuaderno el alumno ve con qué key responde y, si es la del
 * curso, sus interacciones y sus créditos; con su key, nada de eso. */
class NotebookStatusServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);
  private static final AgentChatAllowance.Usage USAGE =
      new AgentChatAllowance.Usage(40, 5, "DAILY", OffsetDateTime.parse("2026-11-19T00:00:00-03:00"),
          ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.COURSE);

  private final AgentChatAllowance allowance = mock(AgentChatAllowance.class);
  private final NotebookKeyResolver keys = mock(NotebookKeyResolver.class);
  private final CreditQueryPort credits = mock(CreditQueryPort.class);
  private final IndividualBudgetService budget = mock(IndividualBudgetService.class);
  private final IndividualBudgetSettings budgetSettings = mock(IndividualBudgetSettings.class);
  private final NotebookSettings settings = new NotebookSettings(true, true, 10, 1000);
  private NotebookStatusService service;

  @BeforeEach
  void setUp() {
    service = new NotebookStatusService(settings, allowance, keys, budget, credits);
    when(budget.settings()).thenReturn(budgetSettings);
    when(budgetSettings.mode()).thenReturn(IndividualBudgetSettings.Mode.OFF);
    when(allowance.usage(COURSE, STUDENT)).thenReturn(USAGE);
    when(allowance.usage(COURSE, STUDENT,
        ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY)).thenReturn(
        new AgentChatAllowance.Usage(200, 0, "DAILY", OffsetDateTime.parse("2026-11-19T00:00:00-03:00"),
            ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY));
    when(keys.resolve(COURSE, ACTOR)).thenReturn(
        new NotebookKeyChoice(null, NotebookKeyChoice.NO_KEY, List.of("openai"), false));
  }

  @Test
  void withTheCourseKeyTheStudentSeesInteractionsAndNoCreditsWhenTheyAreOff() {
    var status = service.status(COURSE, ACTOR);

    assertThat(status.key().source()).isEqualTo("course");
    assertThat(status.usage()).isEqualTo(USAGE);
    assertThat(status.credits()).isEqualTo(new NotebookStatusService.Credits("OFF", null));
    // Con la del curso igual informa el tope de su key, para mostrarlo al elegir.
    assertThat(status.studentDailyLimit()).isEqualTo(200);
    assertThat(service.studentDailyLimit(COURSE, ACTOR)).isEqualTo(200);
    assertThat(service.settings()).isSameAs(settings);
  }

  @Test
  void withCreditsEnforcedTheBalanceIsShownInWholeCredits() {
    when(budgetSettings.enforces(COURSE)).thenReturn(true);
    var balance = new ProviderCostLedgerPort.Balance(new BigDecimal("0.50"), new BigDecimal("0.123456"),
        BigDecimal.ZERO, BigDecimal.ZERO, true);
    var snapshot = mock(IndividualBudgetPort.Snapshot.class);
    when(snapshot.balance()).thenReturn(balance);
    when(budget.mine(COURSE, ACTOR)).thenReturn(snapshot);

    assertThat(service.status(COURSE, ACTOR).credits())
        .isEqualTo(new NotebookStatusService.Credits("ENFORCE", "37654"));
  }

  @Test
  void theCosmeticBalanceIsShownEvenAtZeroWithNoLedgerLookup() {
    var account = CreditReadModel.studentAccount(COURSE, STUDENT);
    when(credits.cosmeticAvailableUsd(account)).thenReturn(Optional.of(new BigDecimal("0.01234567")), Optional.of(BigDecimal.ZERO));

    assertThat(service.status(COURSE, ACTOR).credits()).isEqualTo(new NotebookStatusService.Credits("OBSERVE", "1234"));
    assertThat(service.status(COURSE, ACTOR).credits()).isEqualTo(new NotebookStatusService.Credits("OBSERVE", "0"));
    verify(budget, never()).settings();
    verify(budget, never()).mine(any(), any());
  }

  @Test
  void inObserveModeTheBalanceIsShownToo() {
    when(budgetSettings.mode()).thenReturn(IndividualBudgetSettings.Mode.OBSERVE);
    var snapshot = mock(IndividualBudgetPort.Snapshot.class);
    when(snapshot.balance()).thenReturn(new ProviderCostLedgerPort.Balance(BigDecimal.ONE, BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, true));
    when(budget.mine(COURSE, ACTOR)).thenReturn(snapshot);

    assertThat(service.status(COURSE, ACTOR).credits().enforcement()).isEqualTo("OBSERVE");
  }

  @Test
  void withTheStudentKeyThereAreNoCreditsButTheAbuseCeilingIsReported() {
    var use = new StudentKeyUse(new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID()), "openai");
    when(keys.resolve(COURSE, ACTOR)).thenReturn(new NotebookKeyChoice(use, null, List.of("openai"), true));
    var ceiling = new AgentChatAllowance.Usage(300, 12, "DAILY", OffsetDateTime.parse("2026-11-19T00:00:00-03:00"),
        ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY);
    when(allowance.usage(COURSE, STUDENT,
        ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY)).thenReturn(ceiling);

    var status = service.status(COURSE, ACTOR);

    assertThat(status.key().source()).isEqualTo("student");
    assertThat(status.usage()).isEqualTo(ceiling);
    assertThat(status.credits()).isNull();
    verify(credits, never()).cosmeticAvailableUsd(any());
    verify(budget, never()).mine(any(), any());
  }

  @Test
  void theRemainingOfTheMessagesIsNullOnlyWithTheStudentKey() {
    assertThat(service.remaining(COURSE, ACTOR)).isEqualTo(35);

    var use = new StudentKeyUse(new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID()), "openai");
    when(keys.resolve(COURSE, ACTOR)).thenReturn(new NotebookKeyChoice(use, null, List.of("openai"), true));

    assertThat(service.remaining(COURSE, ACTOR)).isNull();
  }

  @Test
  void aChosenKeyThatIsFailingKeepsTheOwnKeyLaneAndNeverShowsTheCourseCredits() {
    when(keys.resolve(COURSE, ACTOR)).thenReturn(new NotebookKeyChoice(null, NotebookKeyChoice.KEY_FAILING,
        List.of("openai"), true, ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource.STUDENT, "invalid_key"));
    var ceiling = new AgentChatAllowance.Usage(120, 0, "DAILY", OffsetDateTime.parse("2026-11-19T00:00:00-03:00"),
        ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY);
    when(allowance.usage(COURSE, STUDENT,
        ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY)).thenReturn(ceiling);

    var status = service.status(COURSE, ACTOR);

    assertThat(status.key().source()).isEqualTo("course");
    assertThat(status.key().blocked()).isTrue();
    assertThat(status.usage().limit()).isEqualTo(120);
    assertThat(status.credits()).isNull();
    assertThat(service.remaining(COURSE, ACTOR)).isNull();
  }
}
