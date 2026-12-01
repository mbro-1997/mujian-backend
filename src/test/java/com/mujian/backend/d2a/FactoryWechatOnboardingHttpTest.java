package com.mujian.backend.d2a;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.infrastructure.payment.wechat.*;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 真 HTTP、会话、Redis、MySQL；隔离渠道可注入已接收却丢失响应的故障。 */
class FactoryWechatOnboardingHttpTest {
  private final D2CApplicationTest fixture = new D2CApplicationTest();
  private final D2ApplicationTest f = fixture.f;
  private static final String ROOT = "/api/me/factory-wechat-account";

  @TestConfiguration
  static class Channels {
    @Bean
    @Primary
    WechatOnboardingGateway applications() {
      return mock(WechatOnboardingGateway.class);
    }

    @Bean
    @Primary
    WechatBankDirectory bankDirectory() {
      return mock(WechatBankDirectory.class);
    }

    @Bean
    @Primary
    MerchantGateway merchantStatus() {
      return mock(MerchantGateway.class);
    }
  }

  String postKey() {
    return UUID.randomUUID().toString();
  }

  String upload(D2ApplicationTest.User owner, String purpose) throws Exception {
    return f.call(
            "POST",
            ROOT + "/media",
            Map.of("purpose", purpose, "imageBase64", "/9j/AA=="),
            owner,
            null,
            200)
        .get("reference")
        .asString();
  }

  @Test
  void relayResubmitAndRestoreThroughFactoryRoutes() throws Exception {
    f.additionalSources = new Class<?>[] {Channels.class};
    try {
      f.start(0, "--mj.prop.qr-worker-enabled=false", "--mj.trading.recovery-enabled=false");
      D2ApplicationTest.User owner = fixture.supplier();
      D2ApplicationTest.User other = fixture.supplier();
      String factory = f.db.queryForObject("SELECT id FROM factory_profile WHERE owner_user_id=?", String.class, owner.id());
      var codes = mock(com.mujian.backend.infrastructure.wechat.WechatGateway.class);
      when(codes.exchange(anyString(), anyString())).thenAnswer(inv -> f.wx.identities.get(inv.getArgument(0)));
      byte[] png = D2ApplicationTest.png();
      when(codes.miniCode(factory, "pages/custom/factory", "release")).thenReturn(png);
      f.wx.delegate = codes;
      f.call("GET", "/api/public/factories/" + factory, null, null, null, 200);
      f.call("POST", ROOT + "/store-code", null, null, null, 401);
      f.store.failPut = true;
      f.call("POST", ROOT + "/store-code", null, owner, null, 503);
      assertNull(f.db.queryForObject("SELECT store_qr_image_storage_key FROM factory_profile WHERE id=?", String.class, factory));
      f.store.failPut = false;
      var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
        var tasks = pool.invokeAll(java.util.List.<java.util.concurrent.Callable<String>>of(
          () -> f.call("POST", ROOT + "/store-code", null, owner, null, 200).get("factoryId").asString(),
          () -> f.call("POST", ROOT + "/store-code", null, owner, null, 200).get("factoryId").asString()));
        for (var task : tasks) assertEquals(factory, task.get());
      } finally {pool.shutdownNow();}
      verify(codes, times(2)).miniCode(factory, "pages/custom/factory", "release"); // one failed upload + one successful generation
      when(codes.miniCode(anyString(), eq("pages/custom/factory"), eq("release"))).thenReturn(png);
      WechatBankDirectory banks = f.app.getBean(WechatBankDirectory.class);
      WechatOnboardingGateway channel = f.app.getBean(WechatOnboardingGateway.class);
      MerchantGateway status = f.app.getBean(MerchantGateway.class);
      when(banks.banks()).thenReturn(List.of(new Bank("1001", "直连行", "直连行", false)));
      when(channel.upload(any())).thenReturn("official-media");
      when(channel.configured()).thenReturn(true);
      when(channel.platformSerial()).thenReturn("isolated-key");
      when(channel.application(
              any(), anyString(), anyString(), anyString(), anyString(), any(), isNull(), any(), anyString()))
          .thenReturn(f.json.createObjectNode());
      when(channel.submit(anyString(), any(), anyString()))
          .thenThrow(new ApiFailure(503, "SERVICE_UNAVAILABLE", "PAYMENT_CHANNEL_UNAVAILABLE"));
      f.call("GET", ROOT + "/banks", null, f.user(), null, 403);
      f.call("GET", ROOT + "/progress", null, other, null, 404);
      assertTrue(
          f.call("GET", ROOT + "/form", null, owner, null, 200)
              .get("channelConfigured")
              .asBoolean());
      assertEquals(
          "1001",
          f.call("GET", ROOT + "/banks", null, owner, null, 200).get(0).get("code").asString());
      when(banks.provinces()).thenReturn(List.of(new Option("310000", "上海市")));
      when(banks.cities("310000")).thenReturn(List.of(new Option("310100", "上海市")));
      when(banks.branches("1001", "310100")).thenReturn(List.of(new Option("123", "示例支行")));
      for (String route :
          List.of(
              "/provinces",
              "/cities?provinceCode=310000",
              "/branches?bankCode=1001&cityCode=310100"))
        assertEquals(1, f.call("GET", ROOT + route, null, owner, null, 200).size());
      ObjectNode data =
          f.json
              .createObjectNode()
              .put("expectedVersion", 0)
              .put("profileVersion", 1)
              .put("companyName", "道具测试公司")
              .put("registeredAddress", "测试街道二号")
              .put("shortName", "测试道具")
              .put("legalSoleOwner", true)
              .put("signerRole", "legal")
              .put("phone", "13800000000")
              .put("bankCode", "1001")
              .put("accountNumber", "1234567890009");
      ObjectNode legal =
          data.putObject("legal")
              .put("name", "张甲")
              .put("number", "310000200001010013")
              .put("begin", "2020-01-01")
              .put("end", "长期");
      legal.put("front", upload(other, "legal-front")).put("back", upload(owner, "legal-back"));
      f.call("POST", ROOT + "/applications", data, owner, postKey(), 400);
      legal.put("front", upload(owner, "legal-front"));
      String first = postKey();
      f.call("POST", ROOT + "/applications", data, owner, first, 503);
      assertEquals(factory, f.call("GET", ROOT, null, owner, null, 200).get("factoryId").asString());
      String request =
          f.db.queryForObject(
              "SELECT onboarding_request_no FROM factory_wechat_merchant_account WHERE"
                  + " factory_id=?",
              String.class,
              factory);
      assertEquals(
          "****0009",
          f.db.queryForObject(
              "SELECT settlement_account_masked FROM factory_wechat_merchant_account WHERE"
                  + " factory_id=?",
              String.class,
              factory));
      verify(channel, times(1)).submit(eq(request), any(), any());
      f.call("POST", ROOT + "/applications", data, owner, first, 409);
      when(status.query(null, request))
          .thenReturn(new MerchantGateway.Status("1234", request, null, "AUDITING", null));
      f.call("POST", ROOT + "/sync", Map.of(), owner, postKey(), 200);
      f.call("POST", ROOT + "/applications", data, owner, first, 200);
      verify(channel, times(1)).submit(anyString(), any(), anyString());
      when(status.query("1234", request))
          .thenReturn(new MerchantGateway.Status("1234", request, null, "REJECTED", null));
      JsonNode rejected = f.call("POST", ROOT + "/sync", Map.of(), owner, postKey(), 200);
      when(channel.progress("1234", request))
          .thenReturn(
              new Progress(
                  request,
                  "1234",
                  "REJECTED",
                  "NOT_SIGNABLE",
                  null,
                  null,
                  null,
                  List.of(new Issue("account_bank", "请核对开户银行"))));
      assertEquals(
          "account_bank",
          f.call("GET", ROOT + "/progress", null, owner, null, 200)
              .at("/issues/0/field")
              .asString());
      data.put("expectedVersion", rejected.get("version").asInt());
      legal.put("front", upload(owner, "legal-front")).put("back", upload(owner, "legal-back"));
      doReturn("1234").when(channel).submit(eq(request), any(), anyString());
      f.call("POST", ROOT + "/applications", data, owner, postKey(), 200);
      when(status.query("1234", request))
          .thenReturn(
              new MerchantGateway.Status(
                  "1234",
                  request,
                  Long.toUnsignedString(UUID.randomUUID().getMostSignificantBits()),
                  "FINISH",
                  null));
      JsonNode ready = f.call("POST", ROOT + "/sync", Map.of(), owner, postKey(), 200);
      assertEquals("active", ready.get("accountStatus").asString());
      assertEquals("active", ready.get("profitSharingStatus").asString());
      assertEquals(
          2,
          f.db.queryForObject(
              "SELECT COUNT(*) FROM merchant_applyment_attempt WHERE factory_id=? AND"
                  + " out_request_no=? AND state='accepted'",
              Integer.class,
              factory,
              request));
      // 另一工厂的外发中断，只有微信确认没有申请且租约结束才能补交。
      data.put("expectedVersion", 0);
      legal.put("front", upload(other, "legal-front")).put("back", upload(other, "legal-back"));
      f.call("POST", ROOT + "/applications", data, other, postKey(), 503);
      String otherFactory = f.call("GET", ROOT, null, other, null, 200).get("factoryId").asString();
      String otherRequest =
          f.db.queryForObject(
              "SELECT onboarding_request_no FROM factory_wechat_merchant_account WHERE"
                  + " factory_id=?",
              String.class,
              otherFactory);
      when(status.query(null, otherRequest))
          .thenThrow(new ApiFailure(404, "NOT_FOUND", "MERCHANT_APPLICATION_NOT_FOUND"));
      f.call("POST", ROOT + "/sync", Map.of(), other, postKey(), 409);
      f.clock.at = f.clock.at.plusSeconds(61);
      JsonNode recover = f.call("POST", ROOT + "/sync", Map.of(), other, postKey(), 200);
      assertEquals("rejected", recover.get("accountStatus").asString());
      data.put("expectedVersion", recover.get("version").asInt());
      doReturn("5678").when(channel).submit(eq(otherRequest), any(), anyString());
      f.call("POST", ROOT + "/applications", data, other, postKey(), 200);
      verify(channel, times(2)).submit(eq(otherRequest), any(), anyString());
    } finally {
      f.stop();
    }
  }
}
