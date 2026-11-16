package com.example.xmu_sports_booking.local;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Validation for an AES-GCM protected, fixed-lifetime read-only session memo. */
public final class ReadSessionMemo {
  public static final long TTL_MS = 300_000L;
  private ReadSessionMemo() {}
  public static String fingerprint(String authorization) throws Exception {
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(authorization.getBytes(StandardCharsets.UTF_8));
    StringBuilder result = new StringBuilder();
    for (byte value : hash) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
    return result.toString();
  }
  public static boolean valid(JSONObject memo, String fingerprint, long wall, long elapsed, int boot) {
    if (memo == null || boot < 0 || memo.optInt("boot_count", -1) != boot
        || !fingerprint.equals(memo.optString("authorization_fingerprint"))
        || !memo.optString("session").matches("[A-Za-z0-9,-]{1,128}")) return false;
    long issuedWall = memo.optLong("verified_wall", -1), issuedElapsed = memo.optLong("verified_elapsed", -1);
    if (issuedWall <= 0 || issuedElapsed < 0) return false;
    long wallAge = wall - issuedWall, elapsedAge = elapsed - issuedElapsed;
    return wallAge >= 0 && elapsedAge >= 0 && wallAge < TTL_MS && elapsedAge < TTL_MS
        && Math.abs(wallAge - elapsedAge) <= 2000;
  }
}
