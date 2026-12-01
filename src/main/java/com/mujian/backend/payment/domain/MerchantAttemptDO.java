package com.mujian.backend.payment.domain;

import com.mujian.backend.common.enums.MerchantSubmissionState;
import java.time.LocalDateTime;

/** 可恢复的中转请求；不保存微信提交报文。 */
public record MerchantAttemptDO(
    String id,
    String factoryId,
    String requestKey,
    String requestHash,
    String outRequestNo,
    MerchantSubmissionState state,
    LocalDateTime leaseUntil,
    LocalDateTime createdAt) {}
