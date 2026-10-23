package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

// Saldo de un proveedor: la suma de sus keys (2026-10-23). Lo que se consumió
// sin key registrada va aparte y no descuenta de ningún saldo.
/** @param providerKey proveedor, en minusculas
 * @param displayName nombre para mostrar
 * @param fundedUsd saldo cargado en sus keys; cero si no tiene
 * @param consumedUsd consumo de sus keys desde su última corrección
 * @param lastUpdate el movimiento más reciente de sus keys, o nulo
 * @param keys cuántas keys suma y lo consumido sin key */
public record ProviderBalance(
    String providerKey,
    String displayName,
    BigDecimal fundedUsd,
    BigDecimal consumedUsd,
    ProviderFundsEntry lastUpdate,
    ProviderKeys keys) {

  /** @param providerKeyParam proveedor
   * @param displayNameParam nombre para mostrar
   * @param fundedParam saldo cargado
   * @param consumedParam consumo de sus keys
   * @param lastUpdateParam el movimiento más reciente, o {@code null} */
  public ProviderBalance(String providerKeyParam, String displayNameParam, BigDecimal fundedParam,
      BigDecimal consumedParam, ProviderFundsEntry lastUpdateParam) {
    this(providerKeyParam, displayNameParam, fundedParam, consumedParam, lastUpdateParam, ProviderKeys.NONE);
  }

  /** @return lo cargado menos lo consumido por sus keys; negativo si se gasto de mas */
  public BigDecimal remainingUsd() {
    return fundedUsd.subtract(consumedUsd);
  }

  /** @param count cuántas keys suma el proveedor
   * @param withoutKeyUsd consumo de llamadas sin key, que no tiene saldo */
  public record ProviderKeys(int count, BigDecimal withoutKeyUsd) {
    /** Un proveedor sin keys ni consumo sin key. */
    public static final ProviderKeys NONE = new ProviderKeys(0, BigDecimal.ZERO);
  }
}
