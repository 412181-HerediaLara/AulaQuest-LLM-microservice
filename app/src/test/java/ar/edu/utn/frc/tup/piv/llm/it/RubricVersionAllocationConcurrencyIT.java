package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort.Content;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The next-version editor and the rubric-authoring confirmation number versions of the same family
 * from two request threads, each in its own database transaction, against a real PostgreSQL.
 */
class RubricVersionAllocationConcurrencyIT extends AbstractIntegrationIT {
  private static final int ROUNDS = 10;
  private static final int AWAIT_SECONDS = 60;

  @Autowired private InstitutionalRubricPort confirmation;
  @Autowired private RubricVersionManagementPort editor;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private OrganizationScopeContext organizationScope;

  @Test
  void theNextVersionEditorAndTheConfirmationReserveDistinctIncreasingNumbersOnTheSameFamily() throws Exception {
    var transaction = new TransactionTemplate(transactionManager);
    var content = new Content("Concurrent " + UUID.randomUUID(), "Evaluate the student's reasoning.",
        List.of(dimension("autonomy", "Autonomy", 60), dimension("clarity", "Clarity", 40)), null);
    var base = transaction.execute(status -> confirmation.createPublished(content, TEACHER));
    UUID familyId = jdbc.queryForObject("select family_id from llm.rubric_version_v2 where id = ?", UUID.class, base.id());
    assertThat(base.version()).isEqualTo(1);

    List<Integer> editorVersions = new ArrayList<>();
    List<Integer> confirmationVersions = new ArrayList<>();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < ROUNDS; round++) {
        var start = new CyclicBarrier(2);
        Future<Integer> draft = pool.submit(inRequestThread(start, () -> transaction.execute(status ->
            editor.createNextTemplateDraft(base.id(), TEACHER).orElseThrow().version())));
        Future<Integer> confirmed = pool.submit(inRequestThread(start, () -> transaction.execute(status ->
            confirmation.createNextPublished(base.id(), content, TEACHER).orElseThrow().version())));
        editorVersions.add(draft.get(AWAIT_SECONDS, TimeUnit.SECONDS));
        confirmationVersions.add(confirmed.get(AWAIT_SECONDS, TimeUnit.SECONDS));
      }
    } finally {
      pool.shutdownNow();
    }

    List<Integer> all = new ArrayList<>(editorVersions);
    all.addAll(confirmationVersions);
    assertThat(all).doesNotHaveDuplicates().hasSize(2 * ROUNDS);
    assertThat(editorVersions).isSorted().doesNotHaveDuplicates();
    assertThat(confirmationVersions).isSorted().doesNotHaveDuplicates();
    List<Integer> stored = jdbc.queryForList(
        "select version_no from llm.rubric_version_v2 where family_id = ? order by version_no", Integer.class, familyId);
    assertThat(stored).hasSize(2 * ROUNDS + 1).doesNotHaveDuplicates();
    int highest = stored.get(stored.size() - 1);
    assertThat(jdbc.queryForObject("select next_version from llm.rubric_families where id = ?", Integer.class, familyId))
        .isEqualTo(highest + 1);
  }

  private static DimensionCustomInput dimension(String key, String label, int weight) {
    var anchors = new Anchors(new Anchor("Does not reach it", 20, null), new Anchor("Partially", 55, null),
        new Anchor("Reaches it", 90, null));
    return new DimensionCustomInput(key, label, "Criterion of " + key, anchors, BigDecimal.valueOf(weight));
  }

  /** Runs the call in a thread bound to the test organization, released together with its sibling. */
  private <T> Callable<T> inRequestThread(CyclicBarrier start, Callable<T> call) {
    return () -> {
      try (var ignored = organizationScope.bindOrganization(TestOrganization.ID)) {
        start.await(AWAIT_SECONDS, TimeUnit.SECONDS);
        return call.call();
      }
    };
  }
}
