package com.example.xmu_sports_booking.capture;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SessionVerificationTest {
  @Test public void schoolLoginAndOrdersKeepNativeCompanionCookies() {
    assertEquals("login_type=4; COOKIE_IS_APP_UI=0", SportsProtocol.verificationCookies(SportsProtocol.PREFIX + "/index/index/checklogin", null));
    assertEquals("login_type=4; COOKIE_IS_APP_UI=0; PHPSESSID=synthetic", SportsProtocol.verificationCookies(SportsProtocol.PREFIX + "/index/stadium/mySubscribe", "synthetic"));
    assertEquals("", SportsProtocol.verificationCookies("/v3/api.php/WpLogin/UserInfo", null));
  }
  @Test public void rejectedOrderSessionDoesNotDeclareSavedIdentityInvalid() throws Exception {
    try {
      SportsProtocol.checkResponse(SportsProtocol.PREFIX + "/index/stadium/mySubscribe",
          new JSONObject().put("status",0).put("info","登录信息失效，请返回并重新进入"), "p=1");
      fail();
    } catch (SportsProtocol.ReadRejectedException e) {
      assertEquals("READ_CHECK_ORDERS_REJECTED", e.getMessage());
      assertTrue(e.description().startsWith("学校新会话查单未通过"));
    }
  }
}
