package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail;
import java.util.List;
import java.util.UUID;

/** Reads the persisted cases of a Golden Set version. */
public interface GoldenSetCasesPort {
  /** @param goldenSetVersionId Golden Set version to read
   * @return persisted cases in configured order */
  List<GoldenSetCaseDetail> casesOf(UUID goldenSetVersionId);
}
