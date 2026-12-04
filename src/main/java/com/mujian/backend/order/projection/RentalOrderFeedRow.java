package com.mujian.backend.order.projection;

import java.time.LocalDateTime;

/** 列表卡片的摘要字段；案件提示仅对当前页订单读取。 */
public record RentalOrderFeedRow(
    String recordType, String id, String recordNo, int version, LocalDateTime createdAt,
    int amountFen, String stage, String stageDetail, String refundStatus,
    boolean openClaim, boolean openArbitration) {}
