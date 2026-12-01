package com.mujian.backend.prop.projection;

import java.math.BigDecimal;

/** 公开详情使用的道具属性及所属工厂展示资料。 */
public record PropPublicDetailProjection(
    String skuId, String propName, String assetType, String imageKey, String typeCode,
    int dailyRentPriceFen, int depositAmountFen, String factoryId, String factoryName,
    String factoryAvatarUrl, String sizeDesc, BigDecimal lengthCm, BigDecimal widthCm,
    BigDecimal heightCm, String materialDesc, String fireResistantCode, BigDecimal weightKg,
    String transportSuggestion) {}
