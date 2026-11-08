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

  /** Applies defaults to omitted values.
   * @param limit rows per page, or null for the default
   * @param offset rows skipped, or null for 0
   */
  public UsagePage(Integer limit, Integer offset) {
    this.limit = limit == null ? DEFAULT_LIMIT : limit;
    this.offset = offset == null ? 0 : offset;
  }

  /** @return true when the window is within the accepted bounds
   */
  public boolean isValid() {
    return limit >= 1 && limit <= MAX_LIMIT && offset >= 0;
  }
}
