package ar.edu.utn.frc.tup.piv.llm.domain.skill;

/** Newest-first page window over a skill usage history.
 * @param limit rows per page; null applies {@link #DEFAULT_LIMIT}
 * @param offset rows skipped; null means 0
 */
public record UsagePage(Integer limit, Integer offset) {
  /** Page size applied when the caller does not send one. */
  public static final int DEFAULT_LIMIT = 100;
  /** Maximum page size accepted. */
  public static final int MAX_LIMIT = 500;

  /** @return requested page size, or the default when omitted
   */
  public int effectiveLimit() {
    return limit == null ? DEFAULT_LIMIT : limit;
  }

  /** @return requested rows to skip, or 0 when omitted
   */
  public int effectiveOffset() {
    return offset == null ? 0 : offset;
  }

  /** @return true when the window is within the accepted bounds
   */
  public boolean isValid() {
    return effectiveLimit() >= 1 && effectiveLimit() <= MAX_LIMIT && effectiveOffset() >= 0;
  }
}
