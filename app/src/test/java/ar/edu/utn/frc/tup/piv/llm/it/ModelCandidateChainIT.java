package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ModelCandidateChainIT extends AbstractIntegrationIT {
  @Autowired
  private FunctionModelCandidateRepository candidates;

  @Autowired
  private PlatformTransactionManager transactions;

  @BeforeEach
  void removeTutorBackups() {
    jdbc.update("delete from llm.function_model_backups where function='tutor'");
  }

  @AfterEach
  void removeTutorBackupsAfterTest() {
    jdbc.update("delete from llm.function_model_backups where function='tutor'");
  }

  @Test
  void backupTableEnforcesFunctionPriorityAndDeploymentIntegrity() {
    UUID first = fakeDeployment("evaluator");
    UUID second = fakeDeployment("embedding");
    jdbc.update(
        "insert into llm.function_model_backups(organization_id, function,priority,model_deployment_id) values('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor',1,?)",
        first);

    assertThatThrownBy(
            () -> jdbc.update(
                "insert into llm.function_model_backups(organization_id, function,priority,model_deployment_id) values('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor',1,?)",
                second))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.update(
                "insert into llm.function_model_backups(organization_id, function,priority,model_deployment_id) values('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor',2,?)",
                first))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.update(
                "insert into llm.function_model_backups(organization_id, function,priority,model_deployment_id) values('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor',2,?)",
                UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void repositoryLoadsThePrincipalFirstAndAcquiresBothLocksInOneTransaction() {
    UUID principal = fakeDeployment("tutor");
    UUID backup = fakeDeployment("evaluator");
    jdbc.update(
        "insert into llm.function_model_backups(organization_id, function,priority,model_deployment_id) values('a0000000-0000-4000-8000-000000000001'::uuid, 'tutor',1,?)",
        backup);

    new TransactionTemplate(transactions).executeWithoutResult(status -> {
      candidates.lock(ModelFunction.TUTOR);
      assertThat(candidates.lockDeployments(List.of(principal, backup))).hasSize(2);
    });

    var chain = candidates.loadRuntime(ModelFunction.TUTOR);
    assertThat(chain.candidates()).hasSize(2);
    assertThat(chain.candidates().getFirst().priority()).isZero();
    assertThat(chain.candidates().getFirst().deployment().id()).isEqualTo(principal);
    assertThat(chain.candidates().get(1).priority()).isEqualTo(1);
    assertThat(chain.candidates().get(1).deployment().id()).isEqualTo(backup);
  }
}
