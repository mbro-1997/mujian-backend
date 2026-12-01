package com.mujian.backend.payment.vo;

import java.util.List;

/** 工厂开户查询与临时材料回执。汇款指引仅在本人会话中即时返回。 */
public final class MerchantOnboardingVO {
  private MerchantOnboardingVO() {}

  public record Bank(String code, String name, String accountBank, boolean needBankBranch) {}

  public record Option(String code, String name) {}

  public record Material(String reference) {}

  public record StoreCodeView(String factoryId, String imageUrl) {}

  public record Form(
      String factoryName,
      String creditCode,
      String address,
      long profileVersion,
      boolean hasLicense,
      boolean channelConfigured) {}

  public record Issue(String field, String reason) {}

  public record Remittance(
      String payerName,
      String payerAccount,
      int amountFen,
      String recipientName,
      String recipientAccount,
      String recipientBank,
      String city,
      String remark,
      String deadline) {}

  public record Progress(
      String requestNo,
      String applymentId,
      String state,
      String signState,
      String signUrl,
      String legalValidationUrl,
      Remittance remittance,
      List<Issue> issues) {}
}
