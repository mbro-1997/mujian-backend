package com.mujian.backend.common.enums;

/** 同一主分类下可直接展示的具体进度。 */
public enum RentalOrderFeedDetail {
  PENDING_PAYMENT(TradingState.pending_payment.name()),
  PAYMENT_VERIFYING("payment_verifying"),
  PAYMENT_UNAVAILABLE("payment_unavailable"),
  AWAITING_FORMATION("awaiting_formation"),
  REFUND_PROCESSING("refund_processing"),
  REFUNDED_CLOSED(TradingState.refunded_closed.name()),
  EXPIRED(TradingState.expired.name()),
  CLOSED(TradingState.closed.name()),
  PENDING_ACCEPT(TradingState.pending_accept.name()),
  PENDING_OUTBOUND(FulfillmentStage.pending_outbound.name()),
  PENDING_RECEIPT(FulfillmentStage.pending_receipt.name()),
  RECEIPT_CHECKING(FulfillmentStage.receipt_checking.name()),
  RENTING(FulfillmentStage.renting.name()),
  OVERDUE(FulfillmentStage.overdue.name()),
  RETURN_IN_TRANSIT(FulfillmentStage.return_in_transit.name()),
  RETURN_CHECKING(FulfillmentStage.return_checking.name()),
  RETURN_CLOSED(FulfillmentStage.return_closed.name()),
  PENDING_REVIEW(RentalOrderFeedStage.PENDING_REVIEW.code()),
  COMPLETED(TradingState.completed.name()),
  MANUAL_REJECTED(TradingState.manual_rejected.name()),
  TIMEOUT_REJECTED(TradingState.timeout_rejected.name()),
  USER_CANCELLED(TradingState.user_cancelled.name()),
  CANCELLED(TradingState.cancelled.name());

  private final String code;

  RentalOrderFeedDetail(String code) {
    this.code = code;
  }

  /** 返回面向小程序的稳定编码。 */
  public String code() {
    return code;
  }
}
