package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Set del corpus de moderación al que pertenece un caso. */
public enum CorpusDataset {
  /** Práctica: el ADMIN lo edita y la calibración lo usa. */
  CALIBRATION,
  /** Examen: solo lectura; nunca se mira al calibrar. */
  GOLDEN
}
