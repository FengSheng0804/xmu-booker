package com.example.xmu_sports_booking.local;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReadSessionMemoTest {
  private JSONObject memo() throws Exception {
    return new JSONObject().put("session", "synthetic-session").put("boot_count", 12)
        .put("authorization_fingerprint", ReadSessionMemo.fingerprint("authorization"))
        .put("verified_wall", 1000000L).put("verified_elapsed", 10000L);
  }
  private boolean valid(JSONObject memo, long age) throws Exception {
    return ReadSessionMemo.valid(memo, ReadSessionMemo.fingerprint("authorization"),
        1000000L + age, 10000L + age, 12);
  }
  @Test public void fixedDeadlineIsNotExtendedByReuse() throws Exception {
    JSONObject memo = memo();
    assertTrue(valid(memo, 0));
    assertTrue(valid(memo, 299999));
    assertFalse(valid(memo, 300000));
  }
  @Test public void replacementRebootAndClockChangesInvalidate() throws Exception {
    assertFalse(ReadSessionMemo.valid(memo(), ReadSessionMemo.fingerprint("replacement"), 1000001, 10001, 12));
    assertFalse(ReadSessionMemo.valid(memo(), ReadSessionMemo.fingerprint("authorization"), 1000001, 10001, 13));
    assertFalse(ReadSessionMemo.valid(memo(), ReadSessionMemo.fingerprint("authorization"), 1000001, 10001, -1));
    assertFalse(valid(memo(), -1));
    assertFalse(ReadSessionMemo.valid(memo(), ReadSessionMemo.fingerprint("authorization"), 1004000, 10001, 12));
  }
  @Test public void missingOrMalformedMemoCannotRestore() throws Exception {
    assertFalse(valid(null, 0));
    assertFalse(valid(new JSONObject(), 0));
    assertFalse(valid(memo().put("session", "bad;cookie=value"), 0));
    assertFalse(valid(memo().put("verified_elapsed", -1), 0));
  }
}
