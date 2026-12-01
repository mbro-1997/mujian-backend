package com.mujian.backend.payment.controller;

import com.mujian.backend.common.api.ApiResponse;
import com.mujian.backend.common.base.BaseController;
import com.mujian.backend.common.enums.TradingOperation;
import com.mujian.backend.order.service.TradingHttp;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.service.*;
import com.mujian.backend.payment.vo.*;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.*;

/** 工厂进件中转入口，不接受外部工厂 ID、微信原申请号或客户端渠道状态。 */
@RestController
@RequestMapping("/api/me/factory-wechat-account")
public class FactoryWechatOnboardingController extends BaseController {

  private final TradingHttp tradingHttp;
  private final FactoryWechatOnboarding factoryWechatOnboarding;

  public FactoryWechatOnboardingController(
      TradingHttp tradingHttp, FactoryWechatOnboarding factoryWechatOnboarding) {
    this.tradingHttp = tradingHttp;
    this.factoryWechatOnboarding = factoryWechatOnboarding;
  }

  @PostMapping("/store-code")
  public ApiResponse<StoreCodeView> promotion(HttpServletRequest request) {
    return success(request, factoryWechatOnboarding.promotion(tradingHttp.actor(request)));
  }

  /** 获取本人开户表单的可复用资料。 */
  @GetMapping("/form")
  public ApiResponse<Form> form(HttpServletRequest request) {
    return success(request, factoryWechatOnboarding.form(tradingHttp.actor(request)));
  }

  /** 进入补齐页请求官方对公银行列表。 */
  @GetMapping("/banks")
  public ApiResponse<List<Bank>> banks(HttpServletRequest request) {
    return success(request, factoryWechatOnboarding.banks(tradingHttp.actor(request)));
  }

  /** 加载开户省份。 */
  @GetMapping("/provinces")
  public ApiResponse<List<Option>> provinces(HttpServletRequest request) {
    return success(request, factoryWechatOnboarding.provinces(tradingHttp.actor(request)));
  }

  /** 加载选定省份的城市。 */
  @GetMapping("/cities")
  public ApiResponse<List<Option>> cities(
      HttpServletRequest request, @RequestParam String provinceCode) {
    return success(
        request, factoryWechatOnboarding.cities(tradingHttp.actor(request), provinceCode));
  }

  /** 依据银行别名编号与城市取支行。 */
  @GetMapping("/branches")
  public ApiResponse<List<Option>> branches(
      HttpServletRequest request, @RequestParam String bankCode, @RequestParam String cityCode) {
    return success(
        request, factoryWechatOnboarding.branches(tradingHttp.actor(request), bankCode, cityCode));
  }

  /** 图片经内存中转并取得限本厂使用的引用。 */
  @PostMapping("/media")
  public ApiResponse<Material> media(
      HttpServletRequest request, @RequestBody MerchantOnboardingDTO.Relay input) {
    return success(
        request,
        factoryWechatOnboarding.relay(
            tradingHttp.actor(request), input.purpose(), input.imageBase64()));
  }

  /** 首次申请与修改重提使用同一命令及原号恢复。 */
  @PostMapping("/applications")
  public ApiResponse<MerchantAccountVO> submit(
      HttpServletRequest request, @RequestBody MerchantOnboardingDTO input) {
    return success(
        request,
        factoryWechatOnboarding.submit(
            tradingHttp.command(request, TradingOperation.startFactoryMerchantOnboarding), input));
  }

  /** 实时读取微信的原申请回执。 */
  @GetMapping("/progress")
  public ApiResponse<Progress> progress(HttpServletRequest request) {
    return success(request, factoryWechatOnboarding.progress(tradingHttp.actor(request)));
  }
}
