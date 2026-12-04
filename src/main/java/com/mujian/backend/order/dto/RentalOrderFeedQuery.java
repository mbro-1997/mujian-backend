package com.mujian.backend.order.dto;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.api.PageQuery;
import com.mujian.backend.common.enums.RentalOrderFeedView;
import java.time.LocalDateTime;

/** 同一读事务内，列表、计数使用相同的本人身份、筛选条件及业务时刻。 */
public record RentalOrderFeedQuery(
    String buyerId, RentalOrderFeedView view, String keyword, LocalDateTime now,
    boolean active, boolean canStartPayment, PageQuery page) {

  /** 按原订单列表长度校验关键字，去除检索词两端空白。 */
  public static String normalizeKeyword(String keyword) {
    if (keyword == null) return null;
    if (keyword.codePointCount(0, keyword.length()) > 64 || keyword.isBlank()) {
      throw ApiFailure.invalid();
    }
    return keyword.strip();
  }
}
