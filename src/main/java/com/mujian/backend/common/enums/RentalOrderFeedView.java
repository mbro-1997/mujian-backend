package com.mujian.backend.common.enums;

import com.mujian.backend.common.api.ApiFailure;

/** 租赁方可选择的筛选标签；全部也包含正在核实的批次。 */
public enum RentalOrderFeedView {
  ALL("all"),
  PENDING_PAYMENT(RentalOrderFeedStage.PENDING_PAYMENT.code()),
  PENDING_ACCEPTANCE(RentalOrderFeedStage.PENDING_ACCEPTANCE.code()),
  PENDING_RECEIPT(RentalOrderFeedStage.PENDING_RECEIPT.code()),
  RENTING(RentalOrderFeedStage.RENTING.code()),
  RETURNING(RentalOrderFeedStage.RETURNING.code()),
  PENDING_REVIEW(RentalOrderFeedStage.PENDING_REVIEW.code()),
  COMPLETED(RentalOrderFeedStage.COMPLETED.code()),
  CLOSED(RentalOrderFeedStage.CLOSED.code());

  private final String code;

  RentalOrderFeedView(String code) {
    this.code = code;
  }

  /** 取得契约筛选值。 */
  public String code() {
    return code;
  }

  /** 缺省取全部，显式未知值按参数错误处理。 */
  public static RentalOrderFeedView parse(String code) {
    if (code == null) return ALL;
    for (RentalOrderFeedView view : values()) {
      if (view.code.equals(code)) return view;
    }
    throw ApiFailure.invalid();
  }
}
