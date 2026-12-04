package com.mujian.backend.common.enums;

/** 提供卡片详情的业务资源。 */
public enum RentalOrderFeedRecordType {
  CHECKOUT_BATCH(TradingResource.checkout_batch.name()),
  RENTAL_ORDER(TradingResource.rental_order.name());

  private final String code;

  RentalOrderFeedRecordType(String code) {
    this.code = code;
  }

  /** 复用交易资源编码。 */
  public String code() {
    return code;
  }
}
