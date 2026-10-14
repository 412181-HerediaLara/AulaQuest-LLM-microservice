package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SkillCatalogTagNormalizationTest {

  @Test
  void normalizesTrimmedTagNamesIdempotently() {
    SkillCatalogTag tag = new SkillCatalogTag(null, "  MixedCase  ", "MixedCase",
        SkillCatalogTag.TagType.CUSTOM);

    assertThat(tag.name()).isEqualTo("mixedcase");
    SkillCatalogTag normalizedAgain = new SkillCatalogTag(tag.id(), tag.name(), tag.displayName(), tag.type());
    assertThat(normalizedAgain.name()).isEqualTo(tag.name());
  }
}
