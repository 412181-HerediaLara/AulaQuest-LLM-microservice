package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;

/**
 * Los {@code @Repository} traducen IAE/ISE a {@code InvalidDataAccessApiUsageException};
 * una {@link CodedException} no, así que llega intacta al handler HTTP.
 */
class CodedExceptionTranslationTest {

  private final HibernateJpaDialect translator = new HibernateJpaDialect();

  @Test
  void aCodedExceptionIsNotWrappedByTheRepositoryTranslation() {
    var coded = new CodedException(CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE, "inactiva");

    assertThat(translator.translateExceptionIfPossible(coded)).isNull();
  }

  @Test
  void theLegacyStateExceptionWasWrappedByTheSameTranslation() {
    var translated = translator.translateExceptionIfPossible(new IllegalStateException("x"));

    assertThat(translated).isInstanceOf(InvalidDataAccessApiUsageException.class);
  }
}
