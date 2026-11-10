package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ActivePolicyRefreshJob;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ActivePolicyReloader;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ActivatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** MOD-H10a (H10a-T04) contra la base real: una instancia toma la política que otra activó. El
 * clasificador y el recargador son propios de la prueba: la política activa vive en una base que
 * comparten los demás IT y no hay que cambiarles la severidad ni abrir otro contexto de Spring. */
class ModerationPolicyRefreshIT extends AbstractIntegrationIT {

  private static final ChangeContext ADMIN =
      new ChangeContext("it", UUID.fromString("33333333-3333-3333-3333-333333333333"));
  private static final ClassificationResult OMNI_090 =
      new ClassificationResult(0.90, true, "OFFENSIVE", "omni-moderation");

  @Autowired private ModerationPolicyService service;
  @Autowired private ModerationPolicyPort port;
  @Autowired private ModerationGoldenPort golden;
  @Autowired private ModerationProvidersPort providers;

  private int savedWith(double media, double alta) {
    PolicyRecord record = service.createFromCorpus(new CreatePolicyCommand(
        Map.of("omni-moderation", new SeverityThresholds(media, alta)),
        Map.of(),
        Map.of("insult", "INSULT"),
        ADMIN));
    PolicyExams.passing(golden, providers, record);
    return record.version();
  }

  @Test
  void anActivationDoneByAnotherInstanceReachesThisOneAtStartupAndOnTheNextPass() {
    var policy = new ReloadableSeverityClassifier(
        new SeverityClassifier(Map.of("omni-moderation", new SeverityThresholds(0.86, 0.92))),
        ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext::current);
    var job = new ActivePolicyRefreshJob(new ActivePolicyReloader(port, policy));
    assertThat(policy.assess(OMNI_090).severity()).isEqualTo(ModerationSeverity.MEDIA);
    int first = savedWith(0.10, 0.20);
    int second = savedWith(0.10, 0.95);

    service.activate(new ActivatePolicyCommand(first, service.activeVersion().orElse(null), ADMIN,
        null, null));
    job.loadAtStartup();

    assertThat(policy.thresholdsFor("omni-moderation")).isEqualTo(new SeverityThresholds(0.10, 0.20));
    assertThat(policy.assess(OMNI_090).severity()).isEqualTo(ModerationSeverity.ALTA);

    service.activate(new ActivatePolicyCommand(second, first, ADMIN, null, null));
    job.refresh();

    assertThat(policy.thresholdsFor("omni-moderation")).isEqualTo(new SeverityThresholds(0.10, 0.95));
    assertThat(policy.assess(OMNI_090).severity()).isEqualTo(ModerationSeverity.MEDIA);
  }
}
