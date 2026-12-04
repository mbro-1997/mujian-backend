package com.mujian.backend.common.enums;

/** 每张卡片唯一的主分类；processing 只在全部中展示。 */
public enum RentalOrderFeedStage {
  PENDING_PAYMENT("pending_payment"),
  PENDING_ACCEPTANCE("pending_acceptance"),
  PENDING_RECEIPT("pending_receipt"),
  RENTING("renting"),
  RETURNING("returning"),
  PENDING_REVIEW("pending_review"),
  COMPLETED("completed"),
  CLOSED("closed"),
  PROCESSING("processing");

  private final String code;

  RentalOrderFeedStage(String code) {
    this.code = code;
  }

  /** 返回接口与 SQL 共用的分类编码。 */
  public String code() {
    return code;
  }
}
