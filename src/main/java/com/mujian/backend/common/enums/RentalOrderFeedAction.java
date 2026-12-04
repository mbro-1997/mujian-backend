package com.mujian.backend.common.enums;

/** 统一卡片入口；办理时仍由对应业务接口校验。 */
public enum RentalOrderFeedAction {
  VIEW_DETAIL("view_detail"),
  PAY(TradingNextAction.pay.name()),
  SUBMIT_REVIEW("submit_review");

  private final String code;

  RentalOrderFeedAction(String code) {
    this.code = code;
  }

  /** 返回面向小程序的稳定编码。 */
  public String code() {
    return code;
  }
}
