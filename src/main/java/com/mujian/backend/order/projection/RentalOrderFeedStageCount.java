package com.mujian.backend.order.projection;

/** 当前买家每个非空主分类的计数。 */
public record RentalOrderFeedStageCount(String stage, long recordCount) {}
