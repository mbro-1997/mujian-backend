package com.mujian.backend.simulation;

import java.util.Arrays;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("test")
public class SimulationDatabaseGuard {
  public SimulationDatabaseGuard(Environment env, JdbcTemplate db) {
    if (!Arrays.equals(env.getActiveProfiles(), new String[] {"test"})
        || !"mobile-test".equals(env.getProperty("mj.environment"))
        || !"mujian:mobile-test:session"
            .equals(env.getProperty("spring.session.data.redis.namespace"))
        || !"mj_mobile_test".equals(env.getProperty("spring.datasource.username"))
        || !"darkmujian_test".equals(db.queryForObject("SELECT DATABASE()", String.class)))
      throw new IllegalStateException("测试模式必须独立启动并连接专用测试库、账号和会话空间");
    db.queryForObject("SELECT COUNT(*) FROM sim_applyment", Long.class);
  }
}
