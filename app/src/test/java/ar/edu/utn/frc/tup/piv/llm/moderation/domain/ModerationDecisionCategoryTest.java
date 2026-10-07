package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** La categoría pública viaja solo con un BLOCK (contrato, sección 3.3). */
class ModerationDecisionCategoryTest {

    @Test
    void blockCarriesItsCategory() {
        ModerationDecision d = ModerationDecision.verdict(
                "m", "omni-moderation", 90L, "h", new ModerationDecision.Outcome(ModerationSeverity.ALTA, ModerationCategory.THREAT));

        assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(d.getSeverity()).isEqualTo("ALTA");
        assertThat(d.getCategory()).isEqualTo("THREAT");
    }

    /** ALLOW never has a category, even if the provider flagged something under our threshold. */
    @Test
    void allowHasNoCategory() {
        ModerationDecision d = ModerationDecision.verdict(
                "m", "omni-moderation", 90L, "h", new ModerationDecision.Outcome(ModerationSeverity.BAJA, ModerationCategory.THREAT));

        assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(d.getCategory()).isNull();
    }

    /** A BLOCK must never leave without a category: no recognisable one is OTHER, not null. */
    @Test
    void blockWithoutCategoryIsOther() {
        ModerationDecision d = ModerationDecision.verdict(
                "m", "omni-moderation", 90L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, null));

        assertThat(d.getCategory()).isEqualTo("OTHER");
    }

    @Test
    void pendingHasNoCategory() {
        assertThat(ModerationDecision.pending("m", "ENGINE_UNAVAILABLE", "none", 5L, "h").getCategory()).isNull();
    }

    @Test
    void withSeverityAndWithCategoryKeepTheOtherField() {
        ModerationDecision base = ModerationDecision.verdict(
                "m", "omni-moderation", 90L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE));

        assertThat(base.withSeverity("ALTA").getCategory()).isEqualTo("OFFENSIVE");
        assertThat(base.withCategory("THREAT").getSeverity()).isEqualTo("MEDIA");
        assertThat(base.withCategory("THREAT").getCategory()).isEqualTo("THREAT");
    }

    @Test
    void categoryTakesPartInEquality() {
        ModerationDecision a = ModerationDecision.verdict(
                "m", "p", 1L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE));

        assertThat(a.withCategory("THREAT")).isNotEqualTo(a);
        assertThat(a.withCategory("OFFENSIVE")).isEqualTo(a.withCategory("OFFENSIVE"));
        assertThat(a.toString()).contains("category='OFFENSIVE'");
    }
}
