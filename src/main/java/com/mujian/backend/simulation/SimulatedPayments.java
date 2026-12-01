package com.mujian.backend.simulation;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.*;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.infrastructure.payment.wechat.*;
import com.mujian.backend.payment.dto.PaymentAccount;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("test")
public class SimulatedPayments implements PaymentGateway, ProfitSharingGateway {
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final PaymentAccount account;
  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  public SimulatedPayments(
      JdbcTemplate db, ObjectMapper json, @Value("${mj.wechat.app-id}") String app) {
    this.db = db;
    this.json = json;
    account =
        new PaymentAccount(app, "7999999999", "https://simulation.invalid/notifications/payment");
  }

  public PaymentAccount requireReady() {
    return account;
  }

  private void check(PaymentAccount actual) {
    if (!account.appId().equals(actual.appId()) || !account.mchId().equals(actual.mchId()))
      throw ApiFailure.invalid();
  }

  @Transactional
  public String create(Create request) {
    check(request.account());
    db.update(
        "INSERT INTO sim_payment(out_no,prepay_id,intent,expires_at) VALUES(?,?,?,?) ON DUPLICATE"
            + " KEY UPDATE out_no=out_no",
        request.outTradeNo(),
        Ids.next(),
        json.writeValueAsString(request),
        request.expiry());
    var row =
        db.queryForMap(
            "SELECT prepay_id,intent FROM sim_payment WHERE out_no=? FOR UPDATE",
            request.outTradeNo());
    if (!json.readTree(row.get("intent").toString()).equals(json.valueToTree(request)))
      throw ApiFailure.invalid();
    for (var part : request.suborders()) {
      db.update(
          "INSERT INTO sim_payment_part(sub_no,out_no,merchant,total_fen,transaction_id)"
              + " VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE sub_no=sub_no",
          part.outTradeNo(),
          request.outTradeNo(),
          part.subMchid(),
          part.totalFen(),
          Ids.next());
      if (db.queryForObject(
              "SELECT COUNT(*) FROM sim_payment_part WHERE sub_no=? AND out_no=?",
              Integer.class,
              part.outTradeNo(),
              request.outTradeNo())
          != 1) throw ApiFailure.invalid();
    }
    return row.get("prepay_id").toString();
  }

  public Parameters parameters(String app, String prepay) {
    return new Parameters(
        app,
        Long.toString(Instant.now().getEpochSecond()),
        Ids.next(),
        "prepay_id=" + prepay,
        "RSA",
        "SIMULATED_NO_SIGNATURE");
  }

  @Transactional
  public void confirm(String user, String prepay) {
    int changed =
        db.update(
            """
UPDATE sim_payment s JOIN payment_order p ON p.channel_combine_out_trade_no=s.out_no AND p.channel_prepay_id=s.prepay_id
SET s.state='SUCCESS',s.paid_at=COALESCE(s.paid_at,CURRENT_TIMESTAMP(6))
WHERE s.prepay_id=? AND p.buyer_user_id=? AND s.state='NOTPAY' AND s.expires_at>CURRENT_TIMESTAMP(6)
AND p.close_requested_at IS NULL AND p.payment_status IN ('pending','paying')
""",
            prepay,
            user);
    if (changed == 0
        && db.queryForObject(
                "SELECT COUNT(*) FROM sim_payment s JOIN payment_order p ON"
                    + " p.channel_prepay_id=s.prepay_id WHERE s.prepay_id=? AND p.buyer_user_id=?"
                    + " AND s.state='SUCCESS'",
                Integer.class,
                prepay,
                user)
            != 1) throw ApiFailure.invalid();
  }

  public PaymentFact query(Reference ref) {
    check(ref.account());
    var parts =
        db.query(
            """
SELECT s.state,s.paid_at,p.* FROM sim_payment s JOIN sim_payment_part p ON p.out_no=s.out_no WHERE s.out_no=?
""",
            (r, n) -> {
              boolean paid = "SUCCESS".equals(r.getString("state"));
              return new SuborderFact(
                  account.mchId(),
                  r.getString("merchant"),
                  r.getString("sub_no"),
                  paid ? r.getString("transaction_id") : null,
                  r.getString("state"),
                  r.getInt("total_fen"),
                  "CNY",
                  paid ? r.getInt("total_fen") : null,
                  paid ? "CNY" : null,
                  paid
                      ? r.getObject("paid_at", LocalDateTime.class).atZone(ZONE).toInstant()
                      : null);
            },
            ref.outTradeNo());
    return new PaymentFact(
        account.appId(), account.mchId(), ref.outTradeNo(), parts, parts.isEmpty());
  }

  @Transactional
  public PaymentCloseResult close(Reference ref) {
    check(ref.account());
    if (db.update(
            "UPDATE sim_payment SET state='CLOSED' WHERE out_no=? AND state='NOTPAY'",
            ref.outTradeNo())
        == 1) return PaymentCloseResult.accepted;
    var result = query(ref);
    if (result.notFound()) return PaymentCloseResult.not_found;
    if (result.suborders().stream().allMatch(part -> "CLOSED".equals(part.state())))
      return PaymentCloseResult.already_closed;
    throw new ApiFailure(409, "STATE_CONFLICT", "ORDER_STATE_CHANGED");
  }

  private int paidTotal(String merchant, String tx, String subNo) {
    var totals =
        db.queryForList(
            "SELECT p.total_fen FROM sim_payment_part p JOIN sim_payment s ON s.out_no=p.out_no"
                + " WHERE p.transaction_id=? AND p.merchant=? AND s.state='SUCCESS' AND (? IS NULL"
                + " OR p.sub_no=?) FOR UPDATE",
            Integer.class,
            tx,
            merchant,
            subNo,
            subNo);
    if (totals.size() != 1) throw ApiFailure.invalid();
    return totals.get(0);
  }

  // One suborder lock serializes all simulated funds dispositions for its original payment.
  private void checkAvailable(String transactionId, int paid, int amount) {
    long used =
        db.queryForObject(
            """
SELECT COALESCE(SUM(CAST(COALESCE(intent->>'$.refundFen',intent->>'$.amount') AS SIGNED)),0)
FROM sim_money_result WHERE intent->>'$.transactionId'=?
""",
            Long.class,
            transactionId);
    if (amount < 0 || used + amount > paid) throw ApiFailure.invalid();
  }

  private record Receipt(String no, Instant at) {}

  private Receipt receipt(String kind, String no, Object expected, boolean create) {
    if (create)
      db.update(
          "INSERT INTO sim_money_result(kind,out_no,intent,channel_no,completed_at)"
              + " VALUES(?,?,?,?,NOW(6)) ON DUPLICATE KEY UPDATE out_no=out_no",
          kind,
          no,
          json.writeValueAsString(expected),
          Ids.next());
    var rows =
        db.query(
            "SELECT * FROM sim_money_result WHERE kind=? AND out_no=?",
            (r, n) -> {
              if (!json.readTree(r.getString("intent")).equals(json.valueToTree(expected)))
                throw ApiFailure.invalid();
              return new Receipt(
                  r.getString("channel_no"),
                  r.getObject("completed_at", LocalDateTime.class).atZone(ZONE).toInstant());
            },
            kind,
            no);
    return rows.isEmpty() ? null : rows.get(0);
  }

  @Transactional
  public RefundFact refund(RefundRequest r) {
    check(r.account());
    if (paidTotal(r.subMchid(), r.transactionId(), r.outTradeNo()) != r.totalFen()
        || r.refundFen() <= 0) throw ApiFailure.invalid();
    var original = receipt("refund", r.refundNo(), r, false);
    if (original == null) {
      checkAvailable(r.transactionId(), r.totalFen(), r.refundFen());
      receipt("refund", r.refundNo(), r, true);
    }
    return queryRefund(r);
  }

  public RefundFact queryRefund(RefundRequest r) {
    check(r.account());
    var rec = receipt("refund", r.refundNo(), r, false);
    return new RefundFact(
        account.mchId(),
        r.subMchid(),
        r.outTradeNo(),
        r.transactionId(),
        r.refundNo(),
        rec == null ? null : rec.no(),
        rec == null ? null : "SUCCESS",
        r.totalFen(),
        r.refundFen(),
        "CNY",
        rec == null ? null : rec.at(),
        rec == null);
  }

  @Transactional
  public Observation execute(Request r, boolean query) {
    if (!account.mchId().equals(r.platformMerchant()))
      return new Observation(ProfitSharingOutcome.MISMATCH, 0, null);
    var kind = r.finish() ? "unfreeze" : "share";
    int paid = query ? 0 : paidTotal(r.subMerchant(), r.transactionId(), null);
    var rec = receipt(kind, r.outNo(), r, false);
    if (!query && rec == null) {
      checkAvailable(r.transactionId(), paid, r.amount());
      rec = receipt(kind, r.outNo(), r, true);
    }
    if (rec == null) return new Observation(ProfitSharingOutcome.ABSENT, 0, null);
    return new Observation(
        query ? ProfitSharingOutcome.SUCCESS : ProfitSharingOutcome.ACCEPTED,
        query ? r.amount() : 0,
        rec.no());
  }

  public Notification notification(String kind, Headers headers, byte[] body) {
    throw ApiFailure.denied("SIMULATION_QUERY_ONLY");
  }

  public Notification restoreVerifiedNotification(String kind, String serial, String payload) {
    throw ApiFailure.denied("SIMULATION_QUERY_ONLY");
  }
}
