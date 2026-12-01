package com.mujian.backend.payment.dto;

/** 境内企业、居民身份证、法定代表人为唯一最终受益人的进件资料，仅在请求内使用。 */
public record MerchantOnboardingDTO(
    int expectedVersion,
    long profileVersion,
    String companyName,
    String registeredAddress,
    String licenseReference,
    String storeUrl,
    String shortName,
    boolean legalSoleOwner,
    Person legal,
    String signerRole,
    Person agent,
    String phone,
    String bankCode,
    String provinceCode,
    String cityCode,
    String branchCode,
    String accountNumber) {
  public record Relay(String purpose, String imageBase64) {}

  public record Person(
      String name, String number, String front, String back, String begin, String end) {}
}
