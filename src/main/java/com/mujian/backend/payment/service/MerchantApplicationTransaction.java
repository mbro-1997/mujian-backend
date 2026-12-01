package com.mujian.backend.payment.service;

import static com.mujian.backend.common.support.D2Values.*;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.MerchantSubmissionState;
import com.mujian.backend.common.enums.TradingReason;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.factory.mapper.FactoryProfileMapper;
import com.mujian.backend.factory.projection.FactorySourceProjection;
import com.mujian.backend.order.dto.TradingCommand;
import com.mujian.backend.order.service.TradingOperations;
import com.mujian.backend.payment.domain.MerchantAttemptDO;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.mapper.*;
import com.mujian.backend.payment.projection.MerchantSourceProjection;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 工厂锁内持久化原号，网络调用始终在提交事务之后。 */
@Service
public class MerchantApplicationTransaction {
  private final MerchantAttemptMapper merchantAttemptMapper;
  private final MerchantMapper merchantMapper;
  private final FactoryProfileMapper factoryProfileMapper;
  private final TradingOperations tradingOperations;
  private final Clock clock;

  public MerchantApplicationTransaction(
      MerchantAttemptMapper merchantAttemptMapper,
      MerchantMapper merchantMapper,
      FactoryProfileMapper factoryProfileMapper,
      TradingOperations tradingOperations,
      Clock clock) {
    this.merchantAttemptMapper = merchantAttemptMapper;
    this.merchantMapper = merchantMapper;
    this.factoryProfileMapper = factoryProfileMapper;
    this.tradingOperations = tradingOperations;
    this.clock = clock;
  }

  /** 同号同意图恢复使用原申请号；工厂资料被修改时要求重新确认。 */
  @Transactional
  public MerchantAttemptDO reserve(
      String factory, TradingCommand command, MerchantOnboardingDTO input) {
    tradingOperations.lock(command.actor());
    FactorySourceProjection profile =
        factoryProfileMapper.selectFactoryProfileByOwner(command.actor(), true);
    if (profile == null
        || !"active".equals(profile.getFactoryStatus())
        || !factory.equals(profile.getId()))
      throw ApiFailure.denied(TradingReason.SUPPLIER_ROLE_REQUIRED.name());
    if (tradingOperations.replay(command) != null) return null;
    if (Long.parseLong(profile.getProfileVersion()) != input.profileVersion())
      throw conflict("VERSION_CONFLICT");
    MerchantSourceProjection account = merchantMapper.selectMerchantByFactory(factory, true);
    MerchantAttemptDO old =
        merchantAttemptMapper.selectAttemptByFactoryAndKey(factory, command.requestId());
    LocalDateTime now = now(clock);
    if (old != null) {
      if (!old.requestHash().equals(command.requestHash()))
        throw conflict("IDEMPOTENCY_KEY_REUSED");
      if (MerchantSubmissionState.invalid.equals(old.state())) throw ApiFailure.invalid();
      if (!MerchantSubmissionState.sending.equals(old.state())
          || !old.outRequestNo().equals(account.onboardingRequestNo()))
        throw conflict("VERSION_CONFLICT");
      // 租约到期也须先同步微信原单，防止未知结果的重复发送。
      throw conflict(TradingReason.MERCHANT_SUBMISSION_PENDING.name());
    }
    if (account.version() != input.expectedVersion()) throw conflict("VERSION_CONFLICT");
    MerchantAttemptDO pending = merchantAttemptMapper.selectSendingAttemptByFactory(factory);
    if (pending != null) throw conflict(TradingReason.MERCHANT_SUBMISSION_PENDING.name());
    if (!Set.of("not_applied", "rejected", "closed").contains(account.accountStatus()))
      throw conflict("VERSION_CONFLICT");
    String number = account.onboardingRequestNo();
    if (number == null || "closed".equals(account.accountStatus())) number = "MJ_" + Ids.next();
    String id = account.id() == null ? Ids.next() : account.id();
    String masked =
        input.accountNumber().length() > 4
            ? "****" + input.accountNumber().substring(input.accountNumber().length() - 4)
            : "****";
    if (account.id() == null)
      merchantAttemptMapper.insertMerchantAccount(
          id, factory, input.companyName(), number, masked, now);
    else if (merchantAttemptMapper.updateMerchantAccountForSubmission(
            id, factory, input.companyName(), number, masked, now)
        != 1) throw conflict("VERSION_CONFLICT");
    MerchantAttemptDO result =
        new MerchantAttemptDO(
            Ids.next(),
            factory,
            command.requestId(),
            command.requestHash(),
            number,
            MerchantSubmissionState.sending,
            now.plusSeconds(60),
            now);
    merchantAttemptMapper.insertAttempt(result);
    return result;
  }

  /** 只确认当前意图，迟到的回执不得覆盖后续修改。 */
  @Transactional
  public void finish(MerchantAttemptDO attempt, TradingCommand command, String applyment) {
    tradingOperations.lock(command.actor());
    factoryProfileMapper.selectFactoryProfileByOwner(command.actor(), true);
    MerchantAttemptDO current =
        merchantAttemptMapper.selectAttemptByFactoryAndKey(
            attempt.factoryId(), command.requestId());
    if (!MerchantSubmissionState.sending.equals(current.state())) return;
    if (applyment == null) {
      merchantAttemptMapper.updateSendingAttemptState(
          attempt.id(), MerchantSubmissionState.invalid, now(clock));
      merchantAttemptMapper.markSubmissionInvalid(attempt.factoryId(), attempt.outRequestNo());
      return;
    }
    if (merchantAttemptMapper.updateAcceptedApplication(
            attempt.factoryId(), attempt.outRequestNo(), applyment)
        != 1) throw conflict(TradingReason.CHANNEL_IDENTITY_MISMATCH.name());
    MerchantSourceProjection account =
        merchantMapper.selectMerchantByFactory(attempt.factoryId(), true);
    merchantAttemptMapper.updateSendingAttemptState(
        attempt.id(), MerchantSubmissionState.accepted, now(clock));
    tradingOperations.record(command, "factory_wechat_account", account.id(), account.version());
  }
}
