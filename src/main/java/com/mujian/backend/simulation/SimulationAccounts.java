package com.mujian.backend.simulation;

import com.mujian.backend.account.service.RuleAcceptanceService.AcceptedRule;
import com.mujian.backend.account.service.WechatPhoneLoginService;
import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.infrastructure.wechat.WechatGateway.Identity;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("test")
public class SimulationAccounts {
  private record Fixed(String id, String role) {}

  private static final Map<String, Fixed> FIXED =
      Map.of(
          "demander", new Fixed("c98593fa57de414899a803765679bca6", "demander"),
          "demander2", new Fixed("5e009b8edac64396b872095023b6a25d", "demander"),
          "supplier", new Fixed("4abdbdde15d34eebbe3b9cecfe9247a2", "supplier"),
          "supplier2", new Fixed("0b57131a14a94037b709f15cb443c3db", "supplier"));
  private final JdbcTemplate db;
  private final WechatPhoneLoginService login;
  private final String app;

  public SimulationAccounts(
      JdbcTemplate db, WechatPhoneLoginService login, @Value("${mj.wechat.app-id}") String app) {
    this.db = db;
    this.login = login;
    this.app = app;
  }

  @Transactional
  public String create(UUID request, List<AcceptedRule> rules) {
    db.update(
        "INSERT INTO sim_account(request_id) VALUES(?) ON DUPLICATE KEY UPDATE"
            + " request_id=request_id",
        request.toString());
    var row =
        db.queryForMap(
            "SELECT test_no,user_id FROM sim_account WHERE request_id=? FOR UPDATE",
            request.toString());
    if (row.get("user_id") != null) return resolve(row.get("user_id").toString());
    long n = ((Number) row.get("test_no")).longValue();
    if (n > 99999999) throw ApiFailure.invalid();
    String phone = String.format(Locale.ROOT, "+86168%08d", n);
    String id =
        login.registerFresh(new Identity(app, "sim_" + Ids.next(), null, phone, "+86"), rules);
    db.update("UPDATE sim_account SET user_id=? WHERE test_no=?", id, n);
    return id;
  }

  public List<Map<String, Object>> list() {
    return db.queryForList(
        """
        SELECT u.id AS userId,u.nickname,u.register_status AS stage,a.test_no AS number
        FROM sim_account a JOIN sys_user u ON u.id=a.user_id WHERE u.user_status='active'
        ORDER BY a.test_no DESC
        """);
  }

  public String resolve(String key) {
    var fixed = FIXED.get(key);
    String id = fixed == null ? key : fixed.id();
    int eligible =
        db.queryForObject(
            "SELECT COUNT(*) FROM sys_user u WHERE u.id=? AND u.user_status='active' AND NOT"
                + " EXISTS(SELECT 1 FROM admin_account WHERE user_id=u.id)",
            Integer.class,
            id);
    if (eligible != 1) throw ApiFailure.denied("ACCOUNT_ACTION_RESTRICTED");
    if (fixed == null) {
      if (db.queryForObject("SELECT COUNT(*) FROM sim_account WHERE user_id=?", Integer.class, id)
          != 1) throw ApiFailure.denied("PERMISSION_DENIED");
    } else if (db.queryForObject(
            """
SELECT COUNT(*) FROM sys_user u JOIN sys_user_role r ON r.user_id=u.id AND r.enabled=1
WHERE u.id=? AND u.register_status=? AND r.role_code=?
AND (SELECT COUNT(*) FROM sys_user_role t WHERE t.user_id=u.id AND t.enabled=1)=1
AND (?='demander' OR EXISTS(SELECT 1 FROM factory_profile f JOIN factory_onboarding_audit a ON a.id=f.approved_audit_id
 WHERE f.owner_user_id=u.id AND a.applicant_user_id=u.id AND f.factory_status='active' AND a.audit_status='approved'))
""",
            Integer.class,
            id,
            fixed.role().equals("supplier") ? "factory_bound" : "demander_bound",
            fixed.role(),
            fixed.role())
        != 1) throw ApiFailure.invalid();
    return id;
  }
}
