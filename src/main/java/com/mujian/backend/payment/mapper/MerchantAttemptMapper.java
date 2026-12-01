package com.mujian.backend.payment.mapper;

import com.mujian.backend.common.enums.MerchantSubmissionState;
import com.mujian.backend.payment.domain.MerchantAttemptDO;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;

@Mapper
public interface MerchantAttemptMapper {
  /** 判断是否由本平台本次进件产生。 */
  boolean existsAttemptByFactoryAndNumber(
      @Param("factory") String factory, @Param("number") String number);

  /** 锁内查找本厂发送中的申请。 */
  MerchantAttemptDO selectSendingAttemptByFactory(String factory);

  /** 按本厂幂等键恢复原提交。 */
  MerchantAttemptDO selectAttemptByFactoryAndKey(
      @Param("factory") String factory, @Param("key") String key);

  /** 记录发送意图。 */
  int insertAttempt(MerchantAttemptDO attempt);

  /** 锁内转换提交状态。 */
  int updateSendingAttemptState(
      @Param("id") String id,
      @Param("state") MerchantSubmissionState state,
      @Param("until") LocalDateTime until);

  /** 创建本厂收款账户记录。 */
  int insertMerchantAccount(
      @Param("id") String id,
      @Param("factory") String factory,
      @Param("subject") String subject,
      @Param("requestNo") String requestNo,
      @Param("masked") String masked,
      @Param("now") LocalDateTime now);

  /** 保存补件后的原号及脱敏摘要。 */
  int updateMerchantAccountForSubmission(
      @Param("id") String id,
      @Param("factory") String factory,
      @Param("subject") String subject,
      @Param("requestNo") String requestNo,
      @Param("masked") String masked,
      @Param("now") LocalDateTime now);

  /** 核对业务号并关联微信单号。 */
  int updateAcceptedApplication(
      @Param("factory") String factory,
      @Param("number") String number,
      @Param("applyment") String applyment);

  /** 微信确认未受理后允许补件。 */
  int markSubmissionInvalid(@Param("factory") String factory, @Param("number") String number);
}
