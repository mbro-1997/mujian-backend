package com.mujian.backend.infrastructure.payment.wechat;

import static com.mujian.backend.common.support.D2Values.*;
import static com.mujian.backend.infrastructure.payment.wechat.WechatBankDirectory.text;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.TradingReason;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;

/** 境内企业进件；图片和明文只在内存中中转，渠道编号不由客户端指定。 */
@Component
public class WechatOnboardingGateway {
  private final WechatPaymentGateway wechatPaymentGateway;
  private final WechatPaymentCrypto wechatPaymentCrypto;
  private final ObjectMapper objectMapper;

  public WechatOnboardingGateway(
      WechatPaymentGateway wechatPaymentGateway,
      WechatPaymentCrypto wechatPaymentCrypto,
      ObjectMapper objectMapper) {
    this.wechatPaymentGateway = wechatPaymentGateway;
    this.wechatPaymentCrypto = wechatPaymentCrypto;
    this.objectMapper = objectMapper;
  }

  /** 微信 multipart 以 meta JSON 参与商户签名，不签 multipart 边界。 */
  public String upload(byte[] bytes) {
    boolean jpeg =
        bytes.length >= 3
            && bytes[0] == (byte) 255
            && bytes[1] == (byte) 216
            && bytes[2] == (byte) 255;
    boolean png =
        bytes.length >= 8
            && Arrays.equals(
                bytes, 0, 8, new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10}, 0, 8);
    if ((!jpeg && !png) || bytes.length > 2 * 1024 * 1024) throw ApiFailure.invalid();
    String file = jpeg ? "document.jpg" : "document.png", boundary = "mj" + Ids.next();
    String digest;
    try {
      digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
    String meta =
        objectMapper.writeValueAsString(
            objectMapper.createObjectNode().put("filename", file).put("sha256", digest));
    String head =
        "--"
            + boundary
            + "\r\n"
            + "Content-Disposition: form-data; name=\"meta\"\r\n"
            + "Content-Type: application/json\r\n\r\n"
            + meta
            + "\r\n--"
            + boundary
            + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
            + file
            + "\"\r\nContent-Type: "
            + (jpeg ? "image/jpeg" : "image/png")
            + "\r\n\r\n";
    WechatPaymentGateway.Reply reply =
        wechatPaymentGateway.signedExchange(
            wechatPaymentGateway.merchantId(),
            "POST",
            "/v3/merchant/media/upload",
            meta,
            "multipart/form-data; boundary=" + boundary,
            BodyPublishers.concat(
                BodyPublishers.ofString(head),
                BodyPublishers.ofByteArray(bytes),
                BodyPublishers.ofString("\r\n--" + boundary + "--\r\n")),
            null);
    if (reply.status() != 200) throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
    return text(reply.body(), "media_id");
  }

  /** 组装白名单参数，敏感字段逐个按同一微信公钥加密。 */
  public ObjectNode application(
      MerchantOnboardingDTO input,
      String credit,
      String license,
      String shop,
      Bank bank,
      Option branch,
      Map<String, String> media,
      String serial) {
    ObjectNode root = objectMapper.createObjectNode();
    root.put("organization_type", "2")
        .put("owner", true)
        .put("merchant_shortname", input.shortName());
    root.putObject("business_license_info")
        .put("business_license_copy", license)
        .put("business_license_number", credit)
        .put("merchant_name", input.companyName())
        .put("legal_person", input.legal().name())
        .put("company_address", input.registeredAddress());
    MerchantOnboardingDTO.Person legal = input.legal();
    root.putObject("id_card_info")
        .put("id_card_copy", media.get(legal.front()))
        .put("id_card_national", media.get(legal.back()))
        .put("id_card_name", wechatPaymentCrypto.encryptField(serial, legal.name()))
        .put("id_card_number", wechatPaymentCrypto.encryptField(serial, legal.number()))
        .put("id_card_valid_time_begin", legal.begin())
        .put("id_card_valid_time", legal.end());
    boolean agent = "agent".equals(input.signerRole());
    MerchantOnboardingDTO.Person signer = agent ? input.agent() : legal;
    ObjectNode contact =
        root.putObject("contact_info")
            .put("contact_type", agent ? "66" : "65")
            .put("contact_name", wechatPaymentCrypto.encryptField(serial, signer.name()))
            .put(
                "contact_id_card_number", wechatPaymentCrypto.encryptField(serial, signer.number()))
            .put("mobile_phone", wechatPaymentCrypto.encryptField(serial, input.phone()));
    contact.put("contact_id_doc_type", "IDENTIFICATION_TYPE_MAINLAND_IDCARD");
    if (agent)
      contact
          .put("contact_id_doc_copy", media.get(signer.front()))
          .put("contact_id_doc_copy_back", media.get(signer.back()))
          .put("contact_id_doc_period_begin", signer.begin())
          .put("contact_id_doc_period_end", signer.end());
    ObjectNode account =
        root.putObject("account_info")
            .put("bank_account_type", "74")
            .put("account_bank", bank.accountBank())
            .put("account_name", wechatPaymentCrypto.encryptField(serial, input.companyName()))
            .put("account_number", wechatPaymentCrypto.encryptField(serial, input.accountNumber()));
    if (branch != null) account.put("bank_branch_id", branch.code());
    root.putObject("sales_scene_info").put("store_name", shop).put("store_url", input.storeUrl());
    return root;
  }

  /** 本机具备本产品请求签名及回包验签材料，最终受理以渠道为准。 */
  public boolean configured() {
    try {
      wechatPaymentGateway.merchantId();
      wechatPaymentCrypto.merchantSerial();
      wechatPaymentCrypto.platformSerial();
      wechatPaymentCrypto.sign("applyment-config-check");
      return true;
    } catch (ApiFailure unavailable) {
      return false;
    }
  }

  public String platformSerial() {
    return wechatPaymentCrypto.platformSerial();
  }

  /** 微信成功受理才返回申请单号；渠道拒绝与传输结果未知分别处理。 */
  public String submit(String requestNo, ObjectNode application, String serial) {
    String body = objectMapper.writeValueAsString(application.put("out_request_no", requestNo));
    WechatPaymentGateway.Reply reply =
        wechatPaymentGateway.signedExchange(
            wechatPaymentGateway.merchantId(),
            "POST",
            "/v3/ecommerce/applyments/",
            body,
            "application/json",
            BodyPublishers.ofString(body, StandardCharsets.UTF_8),
            serial);
    if (reply.status() == 400 && "PARAM_ERROR".equals(reply.body().path("code").asString()))
      throw ApiFailure.invalid();
    JsonNode id = reply.body().path("applyment_id");
    if (reply.status() != 200
        || !id.isIntegralNumber()
        || !id.asString().matches("[1-9][0-9]{0,31}"))
      throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
    return id.asString();
  }

  /** 原申请实时回执，分开呈现签约、法人验证、汇款和逐项驳回原因。 */
  public Progress progress(String applymentId, String requestNo) {
    JsonNode body = wechatPaymentGateway.merchantResult(applymentId, requestNo);
    MerchantGateway.Status fact = wechatPaymentGateway.merchantStatus(body, applymentId, requestNo);
    String sign =
        "NEED_SIGN".equals(fact.state()) || "UNSIGNED".equals(body.path("sign_state").asString())
            ? body.path("sign_url").asString(null)
            : null;
    String legal =
        "ACCOUNT_NEED_VERIFY".equals(fact.state())
            ? body.path("legal_validation_url").asString(null)
            : null;
    WechatPaymentGateway.validateMerchantUrl(sign);
    WechatPaymentGateway.validateMerchantUrl(legal);
    JsonNode account = body.path("account_validation");
    Remittance remittance = null;
    if ("ACCOUNT_NEED_VERIFY".equals(fact.state()) && account.isObject()) {
      if (!account.path("pay_amount").isIntegralNumber()
          || account.path("pay_amount").asInt(-1) <= 0)
        throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
      remittance =
          new Remittance(
              wechatPaymentCrypto.decryptField(text(account, "account_name")),
              account.hasNonNull("account_no")
                  ? wechatPaymentCrypto.decryptField(text(account, "account_no"))
                  : null,
              account.get("pay_amount").asInt(),
              text(account, "destination_account_name"),
              text(account, "destination_account_number"),
              text(account, "destination_account_bank"),
              text(account, "city"),
              text(account, "remark"),
              text(account, "deadline"));
    }
    List<Issue> issues = new ArrayList<>();
    for (JsonNode detail : body.path("audit_detail"))
      issues.add(new Issue(text(detail, "param_name"), text(detail, "reject_reason")));
    return new Progress(
        fact.requestNo(),
        fact.applymentId(),
        fact.state(),
        body.path("sign_state").asString(null),
        sign,
        legal,
        remittance,
        List.copyOf(issues));
  }
}
