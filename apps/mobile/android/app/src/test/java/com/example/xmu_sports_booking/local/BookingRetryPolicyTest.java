package com.example.xmu_sports_booking.local;

import java.net.SocketTimeoutException;
import org.junit.Test;
import static org.junit.Assert.*;

public class BookingRetryPolicyTest {
  @Test public void timeoutRetriesOnlyBeforeSubmissionAndWithinBudget() {
    Throwable timeout = new SocketTimeoutException();
    assertTrue(BookingRetryPolicy.retry(timeout, false, 1, 0, 120000));
    assertTrue(BookingRetryPolicy.retry(timeout, false, 9, 0, 120000));
    assertFalse(BookingRetryPolicy.retry(timeout, false, BookingRetryPolicy.DEFAULT_MAX_ATTEMPTS, 0, 120000));
    assertFalse(BookingRetryPolicy.retry(timeout, false, 10, 0, 120000, 10));
    assertFalse(BookingRetryPolicy.retry(timeout, true, 1, 0, 120000));
    assertFalse(BookingRetryPolicy.retry(timeout, false, 1, 118500, 120000));
  }
  @Test public void schoolCapacityAndTransientReadFailuresMayRecover() {
    for (String code : new String[]{"NO_AVAILABLE_TARGET", "VENUE_UNAVAILABLE", "SCHOOL_HTTP_FAILED", "READ_CHECK_HTTP_FAILED", "READ_CHECK_ORDERS_REJECTED"})
      assertTrue(code, BookingRetryPolicy.retry(new Exception(code), false, 1, 0, 120000));
    assertTrue(BookingRetryPolicy.transientRead(new RuntimeException(new SocketTimeoutException())));
  }
  @Test public void identityPaymentModelAndAmbiguousSubmissionNeverRestart() {
    for (String code : new String[]{"AUTH_REQUIRED", "OWNER_MISMATCH", "SCHOOL_REJECTED", "PENDING_RECONCILIATION",
        "MODEL_RUNTIME_UNAVAILABLE", "EXTRA_INPUT_REQUIRED", "EXECUTION_STOPPED", "READ_CHECK_IDENTITY_REJECTED", "READ_CHECK_LOGIN_REJECTED"})
      assertFalse(code, BookingRetryPolicy.retry(new Exception(code), false, 1, 0, 120000));
  }
}
