package com.mujian.backend.common.enums;

/** 与主分类并存的提示；一张订单卡片可以有多个。 */
public enum RentalOrderFeedLabel {
  REFUND_IN_PROGRESS("refund_in_progress"),
  REFUNDED(TradingState.refunded.name()),
  REFUND_FAILED(TradingState.refund_failed.name()),
  OVERDUE(FulfillmentStage.overdue.name()),
  CLAIM("claim"),
  ARBITRATION("arbitration");

  private final String code;

  RentalOrderFeedLabel(String code) {
    this.code = code;
  }

  /** 返回面向小程序的稳定编码。 */
  public String code() {
    return code;
  }
}
