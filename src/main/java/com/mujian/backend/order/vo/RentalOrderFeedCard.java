package com.mujian.backend.order.vo;

import java.util.List;

/** 租赁方卡片。金额单位为分，详情入口由 recordType 与 id 确定。 */
public record RentalOrderFeedCard(
    String recordType, String id, String recordNo, int version, String createdAt, int amountFen,
    String stage, String stageDetail, List<String> labels, List<String> actions) {}
