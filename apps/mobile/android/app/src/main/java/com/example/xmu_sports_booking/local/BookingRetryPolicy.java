package com.example.xmu_sports_booking.local;

/** Only unsent transient operations can restart the booking pipeline. */
public final class BookingRetryPolicy {
  public static final int MAX_ATTEMPTS = 10;
  public static final long DELAY_MS = 1500L;
  private BookingRetryPolicy() {}

  public static boolean transientRead(Throwable error) {
    return java.util.Set.of("NETWORK_TIMEOUT", "NETWORK_UNAVAILABLE", "SCHOOL_HTTP_FAILED",
        "READ_CHECK_HTTP_FAILED", "READ_CHECK_ORDERS_REJECTED", "SCHOOL_RESPONSE_INVALID").contains(ExecutionFailure.code(error));
  }

  public static boolean retry(Throwable error, boolean sent, int attempt, long now, long deadline) {
    return !sent && attempt < MAX_ATTEMPTS && now + DELAY_MS < deadline &&
        (transientRead(error) || java.util.Set.of("NO_AVAILABLE_TARGET", "VENUE_UNAVAILABLE")
            .contains(ExecutionFailure.code(error)));
  }
}
