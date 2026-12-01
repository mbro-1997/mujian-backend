package com.mujian.backend.simulation;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.TradingReason;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.infrastructure.payment.wechat.*;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@Profile("test")
public class SimulatedOnboarding implements OnboardingChannel, BankDirectory, MerchantGateway {
  private final JdbcTemplate db;
  private final ObjectMapper json;

  public SimulatedOnboarding(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public boolean configured() {
    return true;
  }

  public String platformSerial() {
    return "simulated";
  }

  public List<Bank> banks() {
    return List.of(
        new Bank("1001", "测试银行", "测试银行", false), new Bank("1002", "测试支行银行", "测试支行银行", true));
  }

  public List<Option> provinces() {
    return List.of(new Option("31", "上海市"));
  }

  public List<Option> cities(String province) {
    return "31".equals(province) ? List.of(new Option("3101", "上海市")) : List.of();
  }

  public List<Option> branches(String bank, String city) {
    return "1002".equals(bank) && "3101".equals(city)
        ? List.of(new Option("10020001", "测试营业部"))
        : List.of();
  }

  public String upload(byte[] bytes) {
    OnboardingChannel.imageFile(bytes);
    return "media_" + Ids.next();
  }

  public ObjectNode application(
      MerchantOnboardingDTO input,
      String credit,
      String license,
      String shop,
      String storeMedia,
      Bank bank,
      Option branch,
      Map<String, String> media,
      String serial) {
    return json
        .createObjectNode(); // Business validation precedes this boundary. Never store the document
    // payload.
  }

  @Transactional
  public String submit(String requestNo, ObjectNode application, String serial) {
    db.update(
        "INSERT INTO sim_applyment(request_no) VALUES (?) ON DUPLICATE KEY UPDATE"
            + " reason=IF(state='REJECTED',NULL,reason),state=IF(state='REJECTED','AUDITING',state)",
        requestNo);
    return db.queryForObject(
        "SELECT CAST(id AS CHAR) FROM sim_applyment WHERE request_no=?", String.class, requestNo);
  }

  record Application(long id, String request, String state, String reason, boolean sharing) {}

  private Application get(String id, String request) {
    List<Application> rows =
        db.query(
            "SELECT * FROM sim_applyment WHERE " + (id == null ? "request_no=?" : "id=?"),
            (r, n) ->
                new Application(
                    r.getLong("id"),
                    r.getString("request_no"),
                    r.getString("state"),
                    r.getString("reason"),
                    r.getBoolean("sharing_ready")),
            id == null ? request : id);
    if (rows.isEmpty())
      throw new ApiFailure(404, "NOT_FOUND", TradingReason.MERCHANT_APPLICATION_NOT_FOUND.name());
    Application app = rows.get(0);
    if (request != null && !request.equals(app.request())) throw ApiFailure.invalid();
    return app;
  }

  public Status query(String id, String request) {
    Application app = get(id, request);
    String merchant =
        List.of("FINISH", "NEED_SIGN").contains(app.state())
            ? Long.toString(7000000000L + app.id())
            : null;
    return new Status("" + app.id(), app.request(), merchant, app.state(), null, app.sharing());
  }

  public Progress progress(String id, String request) {
    Application app = get(id, request);
    String action = "/api/me/simulation/merchant-action";
    return new Progress(
        app.request(),
        "" + app.id(),
        app.state(),
        "FINISH".equals(app.state()) ? "SIGNED" : null,
        "NEED_SIGN".equals(app.state()) ? action : null,
        "ACCOUNT_NEED_VERIFY".equals(app.state()) ? action : null,
        null,
        "REJECTED".equals(app.state())
            ? List.of(new Issue("merchant_name", app.reason()))
            : List.of());
  }

  public void decide(long id, String action, String reason) {
    if ("sharing".equals(action)) {
      if (db.update("UPDATE sim_applyment SET sharing_ready=1 WHERE id=? AND state='FINISH'", id)
          != 1) throw ApiFailure.invalid();
      return;
    }
    String next =
        switch (action) {
          case "approve" -> "NEED_SIGN";
          case "reject" -> "REJECTED";
          case "verify" -> "ACCOUNT_NEED_VERIFY";
          default -> throw ApiFailure.invalid();
        };
    if ("reject".equals(action) && (reason == null || reason.isBlank() || reason.length() > 255))
      throw ApiFailure.invalid();
    if (db.update(
            "UPDATE sim_applyment SET state=?, reason=? WHERE id=? AND state='AUDITING'",
            next,
            "reject".equals(action) ? reason : null,
            id)
        != 1) throw ApiFailure.invalid();
  }

  public void complete(String request, String id, String action) {
    String from =
        switch (action) {
          case "sign" -> "NEED_SIGN";
          case "verify" -> "ACCOUNT_NEED_VERIFY";
          default -> throw ApiFailure.invalid();
        };
    String to = "sign".equals(action) ? "FINISH" : "AUDITING";
    if (db.update(
            "UPDATE sim_applyment SET state=? WHERE request_no=? AND id=? AND state=?",
            to,
            request,
            id,
            from)
        != 1) throw ApiFailure.invalid();
  }
}
