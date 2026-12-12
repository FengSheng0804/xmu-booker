package com.example.xmu_sports_booking.local;

/** Only unsent transient operations can restart the booking pipeline. */
public final class BookingRetryPolicy {
  /** Legacy constant kept for reconcile() loop; use DEFAULT_MAX_ATTEMPTS for new booking logic. */
  public static final int MAX_ATTEMPTS = 30;
  public static final int DEFAULT_MAX_ATTEMPTS = 30;
  public static final int HARD_MAX_ATTEMPTS = 99;
  public static final long DELAY_MS = 1500L;
  private BookingRetryPolicy() {}

  public static boolean transientRead(Throwable error) {
    return java.util.Set.of("NETWORK_TIMEOUT", "NETWORK_UNAVAILABLE", "SCHOOL_HTTP_FAILED",
        "READ_CHECK_HTTP_FAILED", "READ_CHECK_ORDERS_REJECTED", "SCHOOL_RESPONSE_INVALID").contains(ExecutionFailure.code(error));
  }

  public static boolean retry(Throwable error, boolean sent, int attempt, long now, long deadline) {
    return retry(error, sent, attempt, now, deadline, MAX_ATTEMPTS);
  }

  public static boolean retry(Throwable error, boolean sent, int attempt, long now, long deadline, int maxAttempts) {
    return !sent && attempt < maxAttempts && now + DELAY_MS < deadline &&
        (transientRead(error) || java.util.Set.of("NO_AVAILABLE_TARGET", "VENUE_UNAVAILABLE")
            .contains(ExecutionFailure.code(error)));
  }
}
