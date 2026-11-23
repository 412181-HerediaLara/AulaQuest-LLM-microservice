package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Issue #555: la señal RESOURCE_CHANGED entra al outbox con el commit del
 * cambio, una vez por (recurso, alcance), y se va con su rollback. */
class ResourceChangedSignalsIT extends AbstractIntegrationIT {
  @Autowired
  private PlatformTransactionManager transactionManager;

  private final List<String> keys = new ArrayList<>();

  @AfterEach
  void cleanup() {
    for (String key : keys) {
      jdbc.update("delete from llm.event_outbox where event_type = 'RESOURCE_CHANGED' and message_key = ?", key);
    }
  }

  private UUID ownedCourse() {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict do nothing", course, TestOrganization.ID);
    keys.add(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course);
    keys.add(ResourceChangedSignals.COURSE_AI_CONSUMPTION + ":" + course);
    return course;
  }

  private List<Map<String, Object>> rows(String key) {
    return jdbc.queryForList("select topic, organization_id, payload::text as payload from llm.event_outbox"
        + " where event_type = 'RESOURCE_CHANGED' and message_key = ?", key);
  }

  @Test
  void aCommittedTransactionLeavesOneSignalPerResourceAndCourse() {
    UUID course = ownedCourse();
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
      ResourceChangedSignals.credits(jdbc, course);
      ResourceChangedSignals.credits(jdbc, course);
      ResourceChangedSignals.credits(jdbc, course);
    });

    List<Map<String, Object>> rows = rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course);
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().get("topic")).isEqualTo("llm.events");
    assertThat(rows.getFirst().get("organization_id")).isEqualTo(TestOrganization.ID);
    assertThat(rows.getFirst().get("payload").toString())
        .contains("\"resource\": \"llm.course-ai-credits\"")
        .contains("\"course_id\": \"" + course + "\"")
        .contains("\"audience\": \"course_staff\"");
  }

  @Test
  void aRolledBackTransactionLeavesNoSignal() {
    UUID course = ownedCourse();
    assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
      ResourceChangedSignals.credits(jdbc, course);
      throw new IllegalStateException("boom");
    })).isInstanceOf(IllegalStateException.class);

    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course)).isEmpty();
  }

  @Test
  void anotherChangeWhileOneIsPendingDoesNotQueueASecondSignal() {
    UUID course = ownedCourse();
    String key = ResourceChangedSignals.COURSE_AI_CONSUMPTION + ":" + course;
    ResourceChangedSignals.course(jdbc, ResourceChangedSignals.COURSE_AI_CONSUMPTION, course);
    ResourceChangedSignals.course(jdbc, ResourceChangedSignals.COURSE_AI_CONSUMPTION, course);
    assertThat(rows(key)).hasSize(1);

    jdbc.update("update llm.event_outbox set published_at = now() where event_type = 'RESOURCE_CHANGED'"
        + " and message_key = ?", key);
    ResourceChangedSignals.course(jdbc, ResourceChangedSignals.COURSE_AI_CONSUMPTION, course);

    assertThat(rows(key)).hasSize(2);
  }

  @Test
  void aChangeInsideASupportsBlockWithoutATransactionStillLeavesItsSignal() {
    UUID course = ownedCourse();
    TransactionTemplate supports = new TransactionTemplate(transactionManager);
    supports.setPropagationBehavior(TransactionDefinition.PROPAGATION_SUPPORTS);

    supports.executeWithoutResult(status -> ResourceChangedSignals.credits(jdbc, course));

    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course)).hasSize(1);
  }

  @Test
  void aSignalTheRelayIsAlreadySendingDoesNotSwallowTheNextChange() {
    UUID course = ownedCourse();
    String key = ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course;
    ResourceChangedSignals.credits(jdbc, course);
    assertThat(rows(key)).hasSize(1);
    TransactionTemplate relay = new TransactionTemplate(transactionManager);
    TransactionTemplate change = new TransactionTemplate(transactionManager);
    change.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    relay.executeWithoutResult(status -> {
      // El relay toma la fila con for update hasta terminar el envío.
      jdbc.queryForList("select event_id from llm.event_outbox where event_type = 'RESOURCE_CHANGED'"
          + " and message_key = ? for update", key);
      change.executeWithoutResult(nested -> ResourceChangedSignals.credits(jdbc, course));
    });

    assertThat(rows(key)).hasSize(2);
  }

  @Test
  void anInnerRequiresNewTransactionWritesItsOwnSignalWithItsCommit() {
    UUID outerCourse = ownedCourse();
    UUID innerCourse = ownedCourse();
    TransactionTemplate inner = new TransactionTemplate(transactionManager);
    inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
      ResourceChangedSignals.credits(jdbc, outerCourse);
      inner.executeWithoutResult(nested -> ResourceChangedSignals.credits(jdbc, innerCourse));
      throw new IllegalStateException("outer fails after the inner commit");
    })).isInstanceOf(IllegalStateException.class);

    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + innerCourse)).hasSize(1);
    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + outerCourse)).isEmpty();
  }

  @Test
  void aSignalThatFailsInsideTheTransactionDoesNotUndoTheChange() {
    UUID course = ownedCourse();
    // message_key es VARCHAR(200): este recurso hace fallar el insert de la señal.
    String broken = "llm." + "x".repeat(250);

    new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
      ResourceChangedSignals.platform(jdbc, broken);
      ResourceChangedSignals.credits(jdbc, course);
    });

    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course)).hasSize(1);
    assertThat(rows(broken)).isEmpty();
  }

  @Test
  void aSignalThatFailsOutsideATransactionIsOnlyLogged() {
    String broken = "llm." + "y".repeat(250);

    ResourceChangedSignals.platform(jdbc, broken);

    assertThat(rows(broken)).isEmpty();
  }

  @Test
  void aCourseWithoutOwningOrganizationEmitsNothing() {
    UUID course = UUID.randomUUID();
    keys.add(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course);

    ResourceChangedSignals.credits(jdbc, course);

    assertThat(rows(ResourceChangedSignals.COURSE_AI_CREDITS + ":" + course)).isEmpty();
  }

  @Test
  void aPlatformSignalHasNoOrganizationAndAnEmptyScope() {
    keys.add(ResourceChangedSignals.AI_CONSUMPTION);
    jdbc.update("delete from llm.event_outbox where event_type = 'RESOURCE_CHANGED' and message_key = ?",
        ResourceChangedSignals.AI_CONSUMPTION);

    ResourceChangedSignals.platform(jdbc, ResourceChangedSignals.AI_CONSUMPTION);

    List<Map<String, Object>> rows = rows(ResourceChangedSignals.AI_CONSUMPTION);
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().get("organization_id")).isNull();
    assertThat(rows.getFirst().get("payload").toString())
        .contains("\"scope\": {}")
        .contains("\"audience\": \"platform_admins\"");
  }
}
