package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.math.BigDecimal;

/** Dimension weight override stored in a challenge calibration overlay.
 * @param key dimension key
 * @param weight dimension weight */
public record CalibrationDimensionOverride(String key, BigDecimal weight) { }
