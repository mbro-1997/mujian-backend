package com.mujian.backend.payment.service;

import static com.mujian.backend.common.support.D2Values.*;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.TradingReason;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.factory.mapper.FactoryProfileMapper;
import com.mujian.backend.factory.projection.FactorySourceProjection;
import com.mujian.backend.infrastructure.payment.wechat.*;
import com.mujian.backend.infrastructure.storage.PrivateMaterialStore;
import com.mujian.backend.order.dto.TradingCommand;
import com.mujian.backend.order.service.TradingOperations;
import com.mujian.backend.payment.domain.MerchantAttemptDO;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.mapper.MerchantMapper;
import com.mujian.backend.payment.projection.MerchantSourceProjection;
import com.mujian.backend.payment.vo.MerchantAccountVO;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import com.mujian.backend.factory.service.FactoryStoreCode;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.node.ObjectNode;

/** 只接收本工厂资料；微信媒体引用与工厂和证件用途绑定，原始敏感材料不入库。 */
@Service
public class FactoryWechatOnboarding {
  private final MerchantReader merchantReader;
  private final FactoryProfileMapper factoryProfileMapper;
  private final MerchantMapper merchantMapper;
  private final TradingOperations tradingOperations;
  private final MerchantApplicationTransaction merchantApplicationTransaction;
  private final OnboardingChannel wechatOnboardingGateway;
  private final BankDirectory wechatBankDirectory;
  private final PrivateMaterialStore privateMaterialStore;
  private final StringRedisTemplate stringRedisTemplate;
  private final String prefix;
  private final FactoryStoreCode storeCode;
  private final Clock clock;

  public FactoryWechatOnboarding(
      MerchantReader merchantReader,
      FactoryProfileMapper factoryProfileMapper,
      MerchantMapper merchantMapper,
      TradingOperations tradingOperations,
      MerchantApplicationTransaction merchantApplicationTransaction,
      OnboardingChannel wechatOnboardingGateway,
      BankDirectory wechatBankDirectory,
      PrivateMaterialStore privateMaterialStore,
      StringRedisTemplate stringRedisTemplate,
      @Value("${mj.environment:production}") String environment,
      FactoryStoreCode storeCode, Clock clock) {
    this.storeCode = storeCode;
    this.merchantReader = merchantReader;
    this.factoryProfileMapper = factoryProfileMapper;
    this.merchantMapper = merchantMapper;
    this.tradingOperations = tradingOperations;
    this.merchantApplicationTransaction = merchantApplicationTransaction;
    this.wechatOnboardingGateway = wechatOnboardingGateway;
    this.wechatBankDirectory = wechatBankDirectory;
    this.privateMaterialStore = privateMaterialStore;
    this.stringRedisTemplate = stringRedisTemplate;
    prefix = "mj:" + environment + ":wechat-applyment-media:";
    this.clock = clock;
  }

  /** 只读取本厂生效的资料；经营地址与执照注册地址由经办人核对。 */
  public Form form(String actor) {
    merchantReader.factory(actor);
    FactorySourceProjection p = factoryProfileMapper.selectFactoryProfileByOwner(actor, false);
    return new Form(
        p.getFactoryName(),
        p.getUnifiedSocialCreditCode(),
        p.getFactoryAddress(),
        Long.parseLong(p.getProfileVersion()),
        p.getBusinessLicenseUrl() != null,
        wechatOnboardingGateway.configured());
  }

  public StoreCodeView promotion(String actor) {
    String factory = merchantReader.factory(actor);
    String key = storeCode.getOrCreate(factory);
    return new StoreCodeView(factory, privateMaterialStore.sign(key, clock.instant().plusSeconds(300)));
  }

  /** 工厂进入填表页时读取微信对公银行目录。 */
  public List<Bank> banks(String actor) {
    merchantReader.factory(actor);
    return wechatBankDirectory.banks();
  }

  /** 需要支行时加载开户省份。 */
  public List<Option> provinces(String actor) {
    merchantReader.factory(actor);
    return wechatBankDirectory.provinces();
  }

  /** 读取所选省份的开户城市。 */
  public List<Option> cities(String actor, String provinceCode) {
    merchantReader.factory(actor);
    return wechatBankDirectory.cities(provinceCode);
  }

  /** 根据银行及开户城市取得官方支行编号。 */
  public List<Option> branches(String actor, String bankCode, String cityCode) {
    merchantReader.factory(actor);
    return wechatBankDirectory.branches(bankCode, cityCode);
  }

  /** 转交微信后仅缓存与用途绑定的媒体号，上传内容不写入 Servlet 临时目录。 */
  public Material relay(String actor, String purpose, String encoded) {
    String factory = merchantReader.factory(actor);
    if (!Set.of("legal-front", "legal-back", "agent-front", "agent-back", "license")
        .contains(purpose)) throw ApiFailure.invalid();
    byte[] image;
    try {
      image = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException ex) {
      throw ApiFailure.invalid();
    }
    String reference = Ids.next(), media = wechatOnboardingGateway.upload(image);
    stringRedisTemplate
        .opsForValue()
        .set(prefix + factory + ":" + purpose + ":" + reference, media, Duration.ofHours(1));
    return new Material(reference);
  }

  /** 完整校验两种签约人和银行级联后提交一次，断网可按已持久化业务号查询。 */
  public MerchantAccountVO submit(TradingCommand command, MerchantOnboardingDTO input) {
    String factory = merchantReader.factory(command.actor());
    if (tradingOperations.replay(command) != null) return merchantReader.owned(command.actor());
    FactorySourceProjection p =
        factoryProfileMapper.selectFactoryProfileByOwner(command.actor(), false);
    if (p == null || !"active".equals(p.getFactoryStatus()))
      throw ApiFailure.denied(TradingReason.SUPPLIER_ROLE_REQUIRED.name());
    if (Long.parseLong(p.getProfileVersion()) != input.profileVersion())
      throw conflict("VERSION_CONFLICT");
    if (!input.legalSoleOwner()
        || input.shortName().getBytes(StandardCharsets.UTF_8).length > 64
        || !input.accountNumber().matches("[0-9]{4,128}")
        || !input.phone().matches("1[3-9][0-9]{9}")) throw ApiFailure.invalid();
    Map<String, String> media = new HashMap<>();
    document(factory, "legal", input.legal(), media);
    if ("agent".equals(input.signerRole())) document(factory, "agent", input.agent(), media);
    else if (!"legal".equals(input.signerRole()) || input.agent() != null)
      throw ApiFailure.invalid();
    Bank bank =
        wechatBankDirectory.banks().stream()
            .filter(b -> b.code().equals(input.bankCode()))
            .findFirst()
            .orElseThrow(ApiFailure::invalid);
    Option branch = null;
    if (bank.needBankBranch()) {
      if (wechatBankDirectory.provinces().stream()
              .noneMatch(x -> x.code().equals(input.provinceCode()))
          || wechatBankDirectory.cities(input.provinceCode()).stream()
              .noneMatch(x -> x.code().equals(input.cityCode()))) throw ApiFailure.invalid();
      branch =
          wechatBankDirectory.branches(bank.code(), input.cityCode()).stream()
              .filter(x -> x.code().equals(input.branchCode()))
              .findFirst()
              .orElseThrow(ApiFailure::invalid);
    } else if (input.branchCode() != null
        || input.cityCode() != null
        || input.provinceCode() != null) throw ApiFailure.invalid();
    String serial = wechatOnboardingGateway.platformSerial();
    if (input.licenseReference() == null
        && (p.getBusinessLicenseUrl() == null || p.getBusinessLicenseUrl().isBlank()))
      throw ApiFailure.invalid();
    String license =
        input.licenseReference() == null
            ? wechatOnboardingGateway.upload(
                privateMaterialStore.readImage(p.getBusinessLicenseUrl()).bytes())
            : reference(factory, "license", input.licenseReference());
    String storeImage = storeCode.getOrCreate(factory);
    String storeMedia = wechatOnboardingGateway.upload(privateMaterialStore.readImage(storeImage).bytes());
    ObjectNode encrypted =
        wechatOnboardingGateway.application(
            input,
            p.getUnifiedSocialCreditCode(),
            license,
            p.getFactoryName(),
            storeMedia, bank,
            branch,
            media,
            serial);
    MerchantAttemptDO attempt = merchantApplicationTransaction.reserve(factory, command, input);
    if (attempt != null) {
      String applyment;
      try {
        applyment = wechatOnboardingGateway.submit(attempt.outRequestNo(), encrypted, serial);
      } catch (ApiFailure failure) {
        if (failure.status == 400) merchantApplicationTransaction.finish(attempt, command, null);
        throw failure;
      }
      merchantApplicationTransaction.finish(attempt, command, applyment);
    }
    return merchantReader.owned(command.actor());
  }

  /** 校验本人证件期限并解析两个经授权的媒体引用。 */
  private void document(
      String factory, String role, MerchantOnboardingDTO.Person person, Map<String, String> media) {
    if (person == null
        || !person.number().matches("[0-9]{17}[0-9X]")
        || person.front().equals(person.back())) throw ApiFailure.invalid();
    try {
      LocalDate start = LocalDate.parse(person.begin()), today = LocalDate.now(clock);
      if (start.isBefore(LocalDate.of(1900, 1, 1))
          || !start.isBefore(today)
          || (!"长期".equals(person.end())
              && (LocalDate.parse(person.end()).isBefore(today)
                  || !LocalDate.parse(person.end()).isAfter(start)))) throw ApiFailure.invalid();
    } catch (java.time.format.DateTimeParseException e) {
      throw ApiFailure.invalid();
    }
    media.put(person.front(), reference(factory, role + "-front", person.front()));
    media.put(person.back(), reference(factory, role + "-back", person.back()));
  }

  /** 不接受客户端自由提交的微信 media_id。 */
  private String reference(String factory, String purpose, String token) {
    String result =
        stringRedisTemplate.opsForValue().get(prefix + factory + ":" + purpose + ":" + token);
    if (result == null) throw ApiFailure.invalid();
    return result;
  }

  /** 从本人原申请恢复，明文汇款指引只返回申请所属工厂。 */
  public Progress progress(String actor) {
    MerchantSourceProjection record =
        merchantMapper.selectMerchantByFactory(merchantReader.factory(actor), false);
    if (record == null || record.onboardingRequestNo() == null && record.applymentId() == null)
      throw missing();
    return wechatOnboardingGateway.progress(record.applymentId(), record.onboardingRequestNo());
  }
}
