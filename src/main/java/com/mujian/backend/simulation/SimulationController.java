package com.mujian.backend.simulation;

import com.mujian.backend.account.service.RuleAcceptanceService.AcceptedRule;
import com.mujian.backend.common.api.*;
import com.mujian.backend.common.security.*;
import com.mujian.backend.infrastructure.wechat.OfficialWechatGateway;
import com.mujian.backend.payment.mapper.MerchantMapper;
import com.mujian.backend.payment.service.MerchantReader;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("test")
public class SimulationController {
  private final SimulationAccounts accounts;
  private final SessionService sessions;
  private final SimulatedPayments payments;
  private final SimulatedOnboarding onboarding;
  private final MerchantReader merchants;
  private final MerchantMapper mapper;
  private final OfficialWechatGateway wechat;
  private final D2RateLimiter limiter;
  private final JdbcTemplate db;
  private final String app;

  public SimulationController(
      SimulationAccounts accounts,
      SessionService sessions,
      SimulatedPayments payments,
      SimulatedOnboarding onboarding,
      MerchantReader merchants,
      MerchantMapper mapper,
      OfficialWechatGateway wechat,
      D2RateLimiter limiter,
      JdbcTemplate db,
      @Value("${mj.wechat.app-id}") String app) {
    this.accounts = accounts;
    this.sessions = sessions;
    this.payments = payments;
    this.onboarding = onboarding;
    this.merchants = merchants;
    this.mapper = mapper;
    this.wechat = wechat;
    this.limiter = limiter;
    this.db = db;
    this.app = app;
  }

  @GetMapping("/api/public/simulation/mode")
  public Object mode(HttpServletRequest r) {
    return ApiReply.ok(r, Map.of("mode", "test"));
  }

  private void operator(HttpServletRequest r) throws Exception {
    limiter.check("simulation-operator", r.getRemoteAddr(), 60);
    String credential = r.getHeader("X-Test-Operator");
    if (credential == null) throw ApiFailure.denied("PERMISSION_DENIED");
    String actual, file;
    if (credential.matches("Bearer [0-9a-f]{64}")
        && InetAddress.getByName(r.getRemoteAddr()).isLoopbackAddress()) {
      actual = credential.substring(7);
      file = "pair.key";
    } else if (credential.matches("WeChat [A-Za-z0-9_-]{8,256}")) {
      actual =
          HexFormat.of()
              .formatHex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(
                          (app + ":" + wechat.exchangeOpenId(credential.substring(7)))
                              .getBytes(StandardCharsets.UTF_8)));
      file = "developer.sha256";
    } else throw ApiFailure.denied("PERMISSION_DENIED");
    var path = Path.of(".local", "mini-debug", file);
    if (!Files.isRegularFile(path)
        || !MessageDigest.isEqual(
            actual.getBytes(StandardCharsets.US_ASCII),
            Files.readString(path).trim().getBytes(StandardCharsets.US_ASCII)))
      throw ApiFailure.denied("PERMISSION_DENIED");
  }

  record Create(UUID requestId, List<AcceptedRule> acceptedRules) {}

  record Switch(String account) {}

  record Decision(long id, String action, String reason) {}

  record MerchantAction(String id, String action) {}

  record Confirm(String prepayId) {}

  private Object issue(HttpServletRequest r, String id) {
    return ApiReply.ok(
        r, Map.of("userId", id, "token", sessions.create(id, "miniapp").session().getId()));
  }

  @GetMapping("/api/public/simulation/accounts")
  public Object accounts(HttpServletRequest r) throws Exception {
    operator(r);
    return ApiReply.ok(r, accounts.list());
  }

  @PostMapping("/api/public/simulation/accounts")
  public Object create(HttpServletRequest r, @RequestBody Create input) throws Exception {
    operator(r);
    return issue(r, accounts.create(input.requestId(), input.acceptedRules()));
  }

  @PostMapping("/api/public/simulation/switch")
  public Object select(HttpServletRequest r, @RequestBody Switch input) throws Exception {
    operator(r);
    return issue(r, accounts.resolve(input.account()));
  }

  @GetMapping("/api/admin/simulation/applications")
  public Object applications(HttpServletRequest r, @RequestParam(defaultValue = "") String search) {
    return ApiReply.ok(
        r,
        db.queryForList(
            """
SELECT a.id,a.request_no AS requestNo,a.state,a.reason,a.sharing_ready AS sharingReady,f.factory_name AS factoryName FROM sim_applyment a
LEFT JOIN factory_wechat_merchant_account m ON m.onboarding_request_no=a.request_no
LEFT JOIN factory_profile f ON f.id=m.factory_id
WHERE ?='' OR LOCATE(?,f.factory_name)>0 OR a.request_no=? OR CAST(a.id AS CHAR)=? OR f.id=?
ORDER BY a.id DESC LIMIT 100
""",
            search,
            search,
            search,
            search,
            search));
  }

  @PostMapping("/api/admin/simulation/decision")
  public Object decide(HttpServletRequest r, @RequestBody Decision d) {
    onboarding.decide(d.id(), d.action(), d.reason());
    return ApiReply.ok(r, Map.of("accepted", true));
  }

  @PostMapping("/api/me/simulation/merchant-action")
  public Object complete(HttpServletRequest r, Principal user, @RequestBody MerchantAction input) {
    var merchant = mapper.selectMerchantByFactory(merchants.factory(user.getName()), false);
    if (merchant == null || !input.id().equals(merchant.applymentId()))
      throw ApiFailure.denied("PERMISSION_DENIED");
    onboarding.complete(merchant.onboardingRequestNo(), input.id(), input.action());
    return ApiReply.ok(r, Map.of("accepted", true));
  }

  @PostMapping("/api/me/simulation/confirm")
  public Object confirm(HttpServletRequest r, Principal user, @RequestBody Confirm input) {
    payments.confirm(user.getName(), input.prepayId());
    return ApiReply.ok(r, Map.of("accepted", true));
  }
}
