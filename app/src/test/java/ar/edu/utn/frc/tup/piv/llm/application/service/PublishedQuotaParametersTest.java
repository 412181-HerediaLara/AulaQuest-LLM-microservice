package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCache;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PublishedQuotaParametersTest {
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-02T12:00:00Z"), ZoneOffset.UTC);
  private final ParameterCache cache = new ParameterCache();

  @Test
  void withoutAPublishedValueTheConfiguredDailyQuotaApplies() {
    var registry = new QuotaRegistry(CLOCK, 7, cache);

    assertThat(registry.getRemaining(QuotaRegistry.FUNCTION_TUTOR, "s1")).isEqualTo(7);
  }

  @Test
  void aPublishedDailyQuotaOverridesTheConfiguredOneForTheTutorOnly() {
    cache.update(null, ParameterCatalog.CHAT_DAILY_QUERIES_PER_STUDENT, "2", 1);
    var registry = new QuotaRegistry(CLOCK, 7, cache);

    registry.consume(QuotaRegistry.FUNCTION_TUTOR, "s1");
    registry.consume(QuotaRegistry.FUNCTION_TUTOR, "s1");
    assertThatThrownBy(() -> registry.consume(QuotaRegistry.FUNCTION_TUTOR, "s1"))
        .isInstanceOf(QuotaExceededException.class);
    assertThat(registry.getRemaining(QuotaRegistry.FUNCTION_AGENT, "s1")).isEqualTo(20);
  }

  @Test
  void aPerStudentOverrideStillBeatsThePublishedQuota() {
    cache.update(null, ParameterCatalog.CHAT_DAILY_QUERIES_PER_STUDENT, "2", 1);
    var registry = new QuotaRegistry(CLOCK, 7, cache);
    registry.setLimit(QuotaRegistry.FUNCTION_TUTOR, "vip", 50);

    assertThat(registry.getRemaining(QuotaRegistry.FUNCTION_TUTOR, "vip")).isEqualTo(50);
  }

  @Test
  void anOutOfRangePublishedQuotaIsIgnored() {
    cache.update(null, ParameterCatalog.CHAT_DAILY_QUERIES_PER_STUDENT, "0", 1);
    var registry = new QuotaRegistry(CLOCK, 7, cache);

    assertThat(registry.getRemaining(QuotaRegistry.FUNCTION_TUTOR, "s1")).isEqualTo(7);
  }

  @Test
  void thePublishedChallengeLimitReplacesTheConfiguredOne() {
    var policy = new TutorQuotaPolicy(new QuotaRegistry(CLOCK, 60, cache), 15, true, cache);
    assertThat(policy.maxMessagesPerChallenge()).isEqualTo(15);

    cache.update(null, ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE, "20", 1);
    assertThat(policy.maxMessagesPerChallenge()).isEqualTo(20);
  }

  @Test
  void aPublishedZeroTurnsTheChallengeLimitOffAsTheConfiguredZeroDoes() {
    var policy = new TutorQuotaPolicy(new QuotaRegistry(CLOCK, 60, cache), 15, true, cache);

    cache.update(null, ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE, "0", 1);

    assertThat(policy.maxMessagesPerChallenge()).isZero();
  }

  @Test
  void theThreeArgumentConstructorKeepsTheConfiguredLimit() {
    var policy = new TutorQuotaPolicy(new QuotaRegistry(CLOCK, 60), 9, true);

    assertThat(policy.maxMessagesPerChallenge()).isEqualTo(9);
  }
}
