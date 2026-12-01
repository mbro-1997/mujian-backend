package com.mujian.backend.prop.vo;

/** 同一版本的道具展示副本可直接加载，无需续签。 */
public record PublicImageViewVO(String url, String thumbnailUrl, String cacheKey) {}
