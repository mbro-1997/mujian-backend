package com.mujian.backend.infrastructure.payment.wechat;

import static org.junit.jupiter.api.Assertions.*;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Cipher;
import org.junit.jupiter.api.Test;

class WechatOnboardingGatewayTest extends SignedWechatHttpFixture {
  @Test
  void officialBankNamesAndBranchesComeFromSignedDirectory() {
    WechatBankDirectory directory = new WechatBankDirectory(gateway, clock);
    reply.set(
        """
{"total_count":1,"count":1,"offset":0,"data":[{"bank_alias_code":"1001","bank_alias":"示例商行","account_bank":"其他银行","need_bank_branch":true}]}
""");
    Bank bank = directory.banks().get(0);
    assertEquals("其他银行", bank.accountBank());
    assertTrue(bank.needBankBranch());
    directory.banks();
    assertEquals(1, requests.size());
    reply.set(
        """
{"total_count":1,"count":1,"offset":0,"bank_alias_code":"1001","data":[{"bank_branch_id":"123","bank_branch_name":"测试支行"}]}
""");
    assertEquals("123", directory.branches("1001", "310100").get(0).code());
    assertThrows(ApiFailure.class, () -> directory.branches("1002", "310100"));
    reply.set("{\"total_count\":1,\"data\":[{\"province_code\":310000,\"province_name\":\"上海\"}]}");
    assertEquals("310000", directory.provinces().get(0).code());
    badSignature = true;
    assertThrows(ApiFailure.class, () -> directory.cities("310000"));
  }

  @Test
  void mediaUsesSignedMetaAndSubmissionEncryptsBothIdentities() throws Exception {
    WechatOnboardingGateway channel = new WechatOnboardingGateway(gateway, crypto, json);
    reply.set("{\"media_id\":\"media-test\"}");
    assertEquals("media-test", channel.upload(new byte[] {(byte) 255, (byte) 216, (byte) 255, 7}));
    assertTrue(lastBody.get().contains("sha256"));
    assertThrows(ApiFailure.class, () -> channel.upload(new byte[] {3}));
    MerchantOnboardingDTO.Person legal =
        new MerchantOnboardingDTO.Person("陈甲", "310000200001010013", "a", "b", "2010-01-01", "长期");
    MerchantOnboardingDTO.Person agent =
        new MerchantOnboardingDTO.Person("李乙", "310000200001010029", "c", "d", "2011-01-01", "长期");
    MerchantOnboardingDTO data =
        new MerchantOnboardingDTO(
            0,
            1,
            "样例公司",
            "示例地址",
            null,
            "道具",
            true,
            legal,
            "agent",
            agent,
            "13800000000",
            "1001",
            "310000",
            "310100",
            "123",
            "123456780009");
    tools.jackson.databind.node.ObjectNode payload =
        channel.application(
            data,
            "913000000000000001",
            "l",
            "店铺",
            "store-media",
            new Bank("1001", "XX商业银行", "其他银行", true),
            new Option("123", "支行"),
            Map.of("a", "legal1", "b", "legal2", "c", "agent1", "d", "agent2"),
            channel.platformSerial());
    reply.set("{\"applyment_id\":12345678}");
    assertEquals("12345678", channel.submit("MJ_TEST", payload, channel.platformSerial()));
    assertFalse(lastBody.get().contains(data.accountNumber()));
    assertFalse(lastBody.get().contains(agent.number()));
    assertFalse(lastBody.get().contains(legal.number()));
    tools.jackson.databind.JsonNode body = json.readTree(lastBody.get());
    assertEquals("store-media", body.at("/sales_scene_info/store_qr_code").asString());
    assertFalse(body.path("sales_scene_info").has("store_url"));
    assertEquals("其他银行", body.at("/account_info/account_bank").asString());
    assertEquals("agent1", body.at("/contact_info/contact_id_doc_copy").asString());
    assertEquals("66", body.at("/contact_info/contact_type").asString());
    Cipher oaep = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
    oaep.init(Cipher.DECRYPT_MODE, platform.getPrivate());
    assertEquals(
        agent.number(),
        new String(
            oaep.doFinal(
                Base64.getDecoder()
                    .decode(body.at("/contact_info/contact_id_card_number").asString())),
            StandardCharsets.UTF_8));
  }

  @Test
  void progressBindsOriginalAndDecodesPaymentGuide() throws Exception {
    WechatOnboardingGateway channel = new WechatOnboardingGateway(gateway, crypto, json);
    Cipher oaep = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
    oaep.init(Cipher.ENCRYPT_MODE, merchant.getPublic());
    String encrypted =
        Base64.getEncoder().encodeToString(oaep.doFinal("样例公司".getBytes(StandardCharsets.UTF_8)));
    reply.set(
        """
{"applyment_id":12,"out_request_no":"MJ_TEST","applyment_state":"ACCOUNT_NEED_VERIFY",
"legal_validation_url":"https://pay.weixin.qq.com/verify","account_validation":{"account_name":"%s","pay_amount":12,
"destination_account_name":"示例","destination_account_number":"123","destination_account_bank":"行","city":"上海","remark":"样例","deadline":"2026-12-01 12:00:00"}}
"""
            .formatted(encrypted));
    Progress progress = channel.progress(null, "MJ_TEST");
    assertEquals("样例公司", progress.remittance().payerName());
    assertEquals(12, progress.remittance().amountFen());
    assertNotNull(progress.legalValidationUrl());
    assertThrows(ApiFailure.class, () -> channel.progress("13", "MJ_TEST"));
    reply.set(
        """
{"applyment_id":12,"out_request_no":"MJ_TEST","applyment_state":"REJECTED","audit_detail":[{"param_name":"account_bank","reject_reason":"需核对开户银行"}]}
""");
    assertEquals("account_bank", channel.progress("12", "MJ_TEST").issues().get(0).field());
  }
}
